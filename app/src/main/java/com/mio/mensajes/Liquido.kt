package com.mio.mensajes

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RenderNode
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.ScrollView
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.annotation.TargetApi

// Liquid Glass (Android 13 o más): el borde curva como una lente lo que pasa detrás y atrapa la luz
@TargetApi(33)
class Liquid {
    private val shader = try { RuntimeShader(CODE) } catch (e: Exception) { null }

    private var key: List<Float>? = null
    private var made: RenderEffect? = null

    // Solo se vuelve a crear si cambia el tamaño
    fun effect(w: Float, h: Float, radius: Float, d: Float, blur: Float): RenderEffect {
        val now = listOf(w, h, radius, d, blur)
        made?.let { if (now == key) return it }
        return build(w, h, radius, d, blur).also { made = it; key = now }
    }

    private fun build(w: Float, h: Float, radius: Float, d: Float, blur: Float): RenderEffect {
        val soft = RenderEffect.createBlurEffect(maxOf(blur, 0.1f), maxOf(blur, 0.1f), Shader.TileMode.CLAMP)
        val lens = shader ?: return soft
        val bezel = minOf(22 * d, h / 2)
        lens.setFloatUniform("size", w, h)
        lens.setFloatUniform("radius", radius)
        lens.setFloatUniform("bezel", bezel)
        lens.setFloatUniform("shift", bezel * 0.32f)
        val bent = RenderEffect.createRuntimeShaderEffect(lens, "content")
        return if (blur > 0f) RenderEffect.createChainEffect(bent, soft) else bent
    }

    private companion object {
        const val CODE = """
            uniform shader content;
            uniform float2 size;
            uniform float radius;
            uniform float bezel;
            uniform float shift;
            half4 main(float2 p) {
                float2 c = p - size * 0.5;
                float2 q = abs(c) - (size * 0.5 - float2(radius));
                float dist = length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - radius;
                float2 n = (q.x > 0.0 && q.y > 0.0) ? normalize(q) : (q.x > q.y ? float2(1.0, 0.0) : float2(0.0, 1.0));
                n *= sign(c);
                float t = clamp(1.0 + dist / bezel, 0.0, 1.0);
                float bend = t * t * t * shift;
                // Los tres colores juntos: separarlos pintaba arcoíris en el texto
                half4 color = content.eval(p - n * bend);
                float side = dot(n, float2(-0.707, -0.707));
                color.rgb += half3(pow(t, 5.0) * side * side * 0.14);
                return color;
            }
        """
    }
}

// Mayor que cero mientras un cristal graba lo que tiene detrás
var capturing = 0

// Las listas se copian sin su estiramiento de rebote: ese efecto deformaba toda la captura
private fun drawView(v: View, c: Canvas) {
    if ((v !is ScrollView && v !is HorizontalScrollView) || (v as ViewGroup).childCount != 1) { v.draw(c); return }
    v.background?.let {
        val save = c.save()
        c.translate(v.scrollX.toFloat(), v.scrollY.toFloat())
        it.draw(c)
        c.restoreToCount(save)
    }
    val inner = v.getChildAt(0)
    if (inner.visibility != View.VISIBLE || inner.alpha <= 0f) return
    val save = c.save()
    c.translate(inner.left.toFloat(), inner.top.toFloat())
    c.concat(inner.matrix)
    if (inner.alpha < 1f) c.saveLayerAlpha(0f, 0f, inner.width.toFloat(), inner.height.toFloat(), (inner.alpha * 255).toInt())
    c.translate(-inner.scrollX.toFloat(), -inner.scrollY.toFloat())
    inner.draw(c)
    c.restoreToCount(save)
}

// Todas las capas que quedan debajo de este cristal, en el orden en que se ven
fun drawBehind(target: View, c: Canvas) {
    val chain = ArrayList<View>()
    var view: View = target
    chain.add(view)
    while (view.id != android.R.id.content) { view = view.parent as? View ?: break; chain.add(view) }
    chain.reverse()
    val spot = IntArray(2); val base = IntArray(2)
    target.getLocationInWindow(spot); view.getLocationInWindow(base)
    c.translate((base[0] - spot[0]).toFloat(), (base[1] - spot[1]).toFloat())
    for (i in 0 until chain.size - 1) {
        val parent = chain[i] as ViewGroup
        val next = chain[i + 1]
        parent.background?.draw(c)
        val layers = (0 until parent.childCount).map { parent.getChildAt(it) }.sortedBy { it.z }
        for (child in layers) {
            if (child === next) break
            if (child.visibility != View.VISIBLE || child.alpha <= 0f) continue
            val save = c.save()
            c.translate((child.left - parent.scrollX).toFloat(), (child.top - parent.scrollY).toFloat())
            c.concat(child.matrix)
            if (child.alpha < 1f) c.saveLayerAlpha(0f, 0f, child.width.toFloat(), child.height.toFloat(), (child.alpha * 255).toInt())
            c.translate(-child.scrollX.toFloat(), -child.scrollY.toFloat())
            drawView(child, c)
            c.restoreToCount(save)
        }
        c.translate((next.left - parent.scrollX).toFloat(), (next.top - parent.scrollY).toFloat())
        c.concat(next.matrix)
    }
}

// Con el ahorro de batería del teléfono se apagan el desenfoque y la lente
object Ahorro {
    private var saved = false
    private var read = 0L
    fun on(c: android.content.Context): Boolean {
        val now = android.os.SystemClock.uptimeMillis()
        if (read == 0L || now - read > 2000) {
            read = now
            saved = c.getSystemService(android.os.PowerManager::class.java).isPowerSaveMode
        }
        return saved
    }
}

// Huella de todo lo que hay detrás de una vista: cambia en cuanto algo se mueve, se desvanece o se desplaza
private fun mix(h: Int, v: View, depth: Int): Int {
    var n = h * 31 + v.visibility
    if (v.visibility != View.VISIBLE) return n
    n = n * 31 + v.x.toBits()
    n = n * 31 + v.y.toBits()
    n = n * 31 + v.scaleX.toBits()
    n = n * 31 + v.scaleY.toBits()
    n = n * 31 + v.rotation.toBits()
    n = n * 31 + v.alpha.toBits()
    n = n * 31 + v.width
    n = n * 31 + v.height
    n = n * 31 + v.scrollX
    n = n * 31 + v.scrollY
    if (v is ViewGroup && depth > 0) for (i in 0 until v.childCount) n = mix(n, v.getChildAt(i), depth - 1)
    return n
}

fun behindState(view: View, spot: IntArray): Int {
    view.getLocationOnScreen(spot)
    var n = spot[0] * 31 + spot[1]
    var child = view
    while (child.id != android.R.id.content) {
        val parent = child.parent as? ViewGroup ?: break
        n = n * 31 + parent.scrollX
        n = n * 31 + parent.scrollY
        val at = parent.indexOfChild(child)
        for (i in 0 until parent.childCount) {
            val other = parent.getChildAt(i)
            if (other !== child && (other.z < child.z || (other.z == child.z && i < at))) n = mix(n, other, 3)
        }
        child = parent
    }
    return n
}

// La misma lente de los botones, para cualquier fondo o forma
class Lente {
    companion object {
        // La pantalla principal: es lo que se ve detrás de los diálogos, que son otra ventana
        var page: java.lang.ref.WeakReference<View>? = null
    }
    private val node = if (Build.VERSION.SDK_INT >= 31) RenderNode("lente") else null
    private var liquid: Any? = null

    // Dibuja en (0,0)-(w,h) lo que hay detrás de "view", curvado. "x" e "y" son la posición de esa zona dentro de la vista.
    // Devuelve false si no se puede (Android anterior al 13 o dibujo por software)
    fun draw(c: Canvas, view: View, x: Float, y: Float, w: Float, h: Float, radius: Float,
        dark: Boolean, blur: Float, bend: Boolean = true): Boolean {
        if (Build.VERSION.SDK_INT < 33 || node == null || !c.isHardwareAccelerated || w < 1f || h < 1f ||
            Ahorro.on(view.context)) return false
        if (capturing > 0) {
            // Dentro de otra captura se reutiliza lo ya grabado
            if (!node.hasDisplayList()) { view.post { view.invalidate() }; return false }
            c.drawRenderNode(node)
            return true
        }
        node.setPosition(0, 0, w.toInt(), h.toInt())
        val r = node.beginRecording()
        r.drawColor(if (dark) Color.BLACK else Color.WHITE)
        capturing++
        try {
            r.translate(-x, -y)
            val main = page?.get()
            if (main != null && main.isAttachedToWindow && main.rootView !== view.rootView) {
                val from = IntArray(2); val to = IntArray(2)
                main.getLocationOnScreen(from); view.getLocationOnScreen(to)
                val save = r.save()
                r.translate((from[0] - to[0]).toFloat(), (from[1] - to[1]).toFloat())
                main.draw(r)
                r.restoreToCount(save)
            }
            drawBehind(view, r)
        } finally { capturing--; node.endRecording() }
        val d = view.resources.displayMetrics.density
        val lens = liquid as? Liquid ?: Liquid().also { liquid = it }
        node.setRenderEffect(if (bend) lens.effect(w, h, radius, d, blur)
            else RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP))
        c.drawRenderNode(node)
        return true
    }
}
