package com.mio.mensajes

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.annotation.TargetApi

// Liquid Glass (Android 13 o más): el borde curva como una lente lo que pasa detrás y atrapa la luz
@TargetApi(33)
class Liquid {
    private val shader = try { RuntimeShader(CODE) } catch (e: Exception) { null }

    fun effect(w: Float, h: Float, radius: Float, d: Float, blur: Float): RenderEffect {
        val soft = RenderEffect.createBlurEffect(maxOf(blur, 0.1f), maxOf(blur, 0.1f), Shader.TileMode.CLAMP)
        val lens = shader ?: return soft
        val bezel = minOf(22 * d, h / 2)
        lens.setFloatUniform("size", w, h)
        lens.setFloatUniform("radius", radius)
        lens.setFloatUniform("bezel", bezel)
        lens.setFloatUniform("shift", bezel * 0.9f)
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
                half4 color = content.eval(p - n * bend);
                color.r = content.eval(p - n * bend * 1.12).r;
                color.b = content.eval(p - n * bend * 0.88).b;
                float side = dot(n, float2(-0.707, -0.707));
                color.rgb += half3(pow(t, 5.0) * side * side * 0.14);
                return color;
            }
        """
    }
}
