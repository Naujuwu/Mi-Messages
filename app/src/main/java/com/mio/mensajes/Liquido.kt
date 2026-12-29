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

    private val union = try { RuntimeShader(UNION) } catch (e: Exception) { null }

    // "bar" es izquierda, arriba, derecha, abajo; "circles" son tres grupos de x, y, radio
    fun joined(bar: FloatArray, circles: FloatArray, d: Float, blur: Float): RenderEffect {
        val soft = RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP)
        val lens = union ?: return soft
        val bezel = minOf(22 * d, (bar[3] - bar[1]) / 2)
        lens.setFloatUniform("bar", bar[0], bar[1], bar[2], bar[3])
        lens.setFloatUniform("one", circles[0], circles[1], circles[2])
        lens.setFloatUniform("two", circles[3], circles[4], circles[5])
        lens.setFloatUniform("three", circles[6], circles[7], circles[8])
        lens.setFloatUniform("bezel", bezel)
        lens.setFloatUniform("shift", bezel * 0.32f)
        return RenderEffect.createChainEffect(RenderEffect.createRuntimeShaderEffect(lens, "content"), soft)
    }

    private companion object {
        const val UNION = """
            uniform shader content;
            uniform float4 bar;
            uniform float3 one;
            uniform float3 two;
            uniform float3 three;
            uniform float bezel;
            uniform float shift;
            float shape(float2 p) {
                float2 half_ = (bar.zw - bar.xy) * 0.5;
                float2 q = abs(p - (bar.xy + half_)) - (half_ - float2(half_.y));
                float best = length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - half_.y;
                best = min(best, length(p - one.xy) - one.z);
                best = min(best, length(p - two.xy) - two.z);
                return min(best, length(p - three.xy) - three.z);
            }
            half4 main(float2 p) {
                float dist = shape(p);
                float2 g = float2(shape(p + float2(1.0, 0.0)) - shape(p - float2(1.0, 0.0)),
                    shape(p + float2(0.0, 1.0)) - shape(p - float2(0.0, 1.0)));
                float2 n = g / max(length(g), 0.001);
                float t = clamp(1.0 + dist / bezel, 0.0, 1.0);
                half4 color = content.eval(p - n * (t * t * t * shift));
                float side = dot(n, float2(-0.707, -0.707));
                color.rgb += half3(pow(t, 5.0) * side * side * 0.14);
                return color;
            }
        """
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

// Un cristal nunca copia el efecto de otro cristal: si no, cada uno repite el trabajo de todos
// los anteriores (se duplica con cada elemento) y la app se congela
private fun isGlass(v: View) = v is Glass || v is TapbackGlass || v.background is LiquidGlass
private fun hasGlass(v: View): Boolean {
    // Un mapa (WebView) también obliga a recorrer la vista por partes, para saltarlo
    if (isGlass(v) || v is android.webkit.WebView) return true
    if (v is ViewGroup) for (i in 0 until v.childCount) if (hasGlass(v.getChildAt(i))) return true
    return false
}

// Copia una vista y lo que contiene. Las listas van sin su estiramiento de rebote, que deformaba la captura
fun drawView(v: View, c: Canvas) {
    // Nunca copiar un WebView dentro de un efecto: Android cierra la app al dibujarlo en una capa
    if (v is android.webkit.WebView) return
    val list = v is ScrollView || v is HorizontalScrollView
    if (!list && !hasGlass(v)) { v.draw(c); return }
    // El fondo se pinta directamente: durante una captura los cristales salen planos, solo con su tinte
    v.background?.let {
        val save = c.save()
        c.translate(v.scrollX.toFloat(), v.scrollY.toFloat())
        it.setBounds(0, 0, v.width, v.height)
        it.draw(c)
        c.restoreToCount(save)
    }
    val group = v as? ViewGroup ?: return
    val outer = c.save()
    if (list || group.clipChildren) c.clipRect(v.scrollX, v.scrollY, v.scrollX + v.width, v.scrollY + v.height)
    for (i in 0 until group.childCount) {
        val child = group.getChildAt(i)
        if (child.visibility != View.VISIBLE || child.alpha <= 0f) continue
        val save = c.save()
        c.translate(child.left.toFloat(), child.top.toFloat())
        c.concat(child.matrix)
        // Lo que queda fuera de la zona capturada no se dibuja
        if (!c.quickReject(0f, 0f, child.width.toFloat(), child.height.toFloat(), Canvas.EdgeType.BW)) {
            if (child.alpha < 1f) c.saveLayerAlpha(0f, 0f, child.width.toFloat(), child.height.toFloat(), (child.alpha * 255).toInt())
            c.translate(-child.scrollX.toFloat(), -child.scrollY.toFloat())
            drawView(child, c)
        }
        c.restoreToCount(save)
    }
    c.restoreToCount(outer)
}

// Una fila deslizable que no pasa por debajo de la vista no tiene por qué entrar en su captura,
// ni su desplazamiento o rebote mover lo que se ve dentro
private fun apart(other: View, target: View): Boolean {
    if (other !is HorizontalScrollView) return false
    val a = IntArray(2); val b = IntArray(2)
    other.getLocationOnScreen(a); target.getLocationOnScreen(b)
    return a[0] >= b[0] + target.width || a[0] + other.width <= b[0] ||
        a[1] >= b[1] + target.height || a[1] + other.height <= b[1]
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
            if (child.visibility != View.VISIBLE || child.alpha <= 0f || apart(child, target)) continue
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
    if (v is ScrollView && v.childCount == 1 && depth > 1) {
        val inner = v.getChildAt(0) as? ViewGroup ?: return mix(n, v.getChildAt(0), depth - 1)
        n = n * 31 + inner.height
        n = n * 31 + inner.x.toBits()
        val top = v.scrollY - inner.top
        for (i in 0 until inner.childCount) {
            val row = inner.getChildAt(i)
            if (row.bottom + row.translationY > top && row.top + row.translationY < top + v.height) n = mix(n, row, depth - 2)
        }
        return n
    }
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
            if (other !== child && !apart(other, view) && (other.z < child.z || (other.z == child.z && i < at)))
                n = mix(n, other, 3)
        }
        child = parent
    }
    return n
}

// ¿Hay un mapa (WebView) justo detrás de esta vista? No se puede copiar, así que no se finge con otra cosa
fun mapBehind(view: View): Boolean {
    val mine = android.graphics.Rect()
    if (!view.getGlobalVisibleRect(mine)) return false
    fun covers(v: View): Boolean {
        if (v.visibility != View.VISIBLE) return false
        if (v is android.webkit.WebView) {
            val area = android.graphics.Rect()
            return v.getGlobalVisibleRect(area) && android.graphics.Rect.intersects(area, mine)
        }
        return v is ViewGroup && (0 until v.childCount).any { covers(v.getChildAt(it)) }
    }
    var child = view
    while (child.id != android.R.id.content) {
        val parent = child.parent as? ViewGroup ?: break
        for (i in 0 until parent.indexOfChild(child)) if (covers(parent.getChildAt(i))) return true
        child = parent
    }
    return false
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
        dark: Boolean, blur: Float, custom: (() -> RenderEffect)? = null): Boolean {
        if (Build.VERSION.SDK_INT < 33 || node == null || !c.isHardwareAccelerated || w < 1f || h < 1f ||
            Ahorro.on(view.context)) return false
        // Dentro de otra captura no hay efecto (ver drawView)
        if (capturing > 0) return false
        // Sobre un mapa solo va el tinte: así se ve el mapa real y no la pantalla que hay detrás
        if (mapBehind(view)) return false
        node.setPosition(0, 0, w.toInt(), h.toInt())
        val r = node.beginRecording()
        r.drawColor(if (dark) Color.BLACK else Color.WHITE)
        capturing++
        try {
            r.clipRect(0f, 0f, w, h)
            r.translate(-x, -y)
            val main = page?.get()
            if (main != null && main.isAttachedToWindow && main.rootView !== view.rootView) {
                val from = IntArray(2); val to = IntArray(2)
                main.getLocationOnScreen(from); view.getLocationOnScreen(to)
                val save = r.save()
                r.translate((from[0] - to[0]).toFloat(), (from[1] - to[1]).toFloat())
                drawView(main, r)
                r.restoreToCount(save)
            }
            drawBehind(view, r)
        } finally { capturing--; node.endRecording() }
        val d = view.resources.displayMetrics.density
        val lens = liquid as? Liquid ?: Liquid().also { liquid = it }
        node.setRenderEffect(custom?.invoke() ?: lens.effect(w, h, radius, d, blur))
        c.drawRenderNode(node)
        return true
    }
}
