package dev.bstdlss.render;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;

import java.nio.FloatBuffer;

/**
 * Self-contained OpenGL 3.2 Core Profile Shader & Full-Screen Pass Manager for BST DLSS.
 * Features:
 * - Exact 4x4 Matrix4 3D Reprojection Motion Vector extraction (including infinite skybox reprojection)
 * - 5-Tap Edge-Adaptive Catmull-Rom EASU Upscaler with YCoCg-like variance-clipped temporal anti-smear
 * - Depth-Aware Crystal Horizon RCAS Sharpening (keeps distant terrain sharp without halo ringing)
 */
public final class GlShaderManager {
    private static boolean initialized = false;
    private static int emptyVao = 0;

    // Program 1: MRT Extraction (Color + R32F Depth + RG16F Motion Vectors)
    private static int progMvExtract = 0;
    private static int uMvColorTex = -1;
    private static int uMvDepthTex = -1;
    private static int uMvUvScale = -1;
    private static int uMvRenderSize = -1;
    private static int uMvJitterUv = -1;
    private static int uMvClipToPrevClip = -1;
    private static int uMvClipToPrevClipRot = -1;

    // Program 2: Composite + Depth-Aware Crystal RCAS Sharpening + Anti-Ghost Frame Interpolation
    private static int progCompositeRcas = 0;
    private static int uCompCurrentTex = -1;
    private static int uCompHistoryTex = -1;
    private static int uCompMvTex = -1;
    private static int uCompDepthTex = -1;
    private static int uCompRenderSize = -1;
    private static int uCompOutSize = -1;
    private static int uCompSharpness = -1;
    private static int uCompCrispMode = -1;
    private static int uCompFarHorizonCrisp = -1;
    private static int uCompFrameGenBlend = -1;

    // Program 3: 5-Tap Catmull-Rom EASU + Variance-Clipped Temporal Fallback Upscaler
    private static int progFallbackUpscale = 0;
    private static int uFbColorTex = -1;
    private static int uFbHistoryTex = -1;
    private static int uFbMvTex = -1;
    private static int uFbDepthTex = -1;
    private static int uFbUvScale = -1;
    private static int uFbRenderSize = -1;
    private static int uFbOutSize = -1;
    private static int uFbSharpness = -1;
    private static int uFbFarHorizonCrisp = -1;
    private static int uFbReset = -1;

    private static final FloatBuffer MAT_BUF_FULL = BufferUtils.createFloatBuffer(16);
    private static final FloatBuffer MAT_BUF_ROT = BufferUtils.createFloatBuffer(16);

    private static final String VERT_FULLSCREEN =
        "#version 150 core\n" +
        "out vec2 vUv;\n" +
        "void main() {\n" +
        "    vec2 pos = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);\n" +
        "    vUv = pos;\n" +
        "    gl_Position = vec4(pos * 2.0 - 1.0, 0.0, 1.0);\n" +
        "}\n";

    private static final String FRAG_MV_EXTRACT =
        "#version 150 core\n" +
        "in vec2 vUv;\n" +
        "uniform sampler2D uColorTex;\n" +
        "uniform sampler2D uDepthTex;\n" +
        "uniform vec2 uUvScale;\n" +
        "uniform vec2 uRenderSize;\n" +
        "uniform vec2 uJitterUv;\n" +
        "uniform mat4 uClipToPrevClip;\n" +
        "uniform mat4 uClipToPrevClipRot;\n" +
        "out vec4 outColor;\n" +
        "out vec4 outDepth;\n" +
        "out vec4 outMotionVec;\n" +
        "void main() {\n" +
        "    ivec2 pix = clamp(ivec2(gl_FragCoord.xy), ivec2(0), ivec2(uRenderSize) - ivec2(1));\n" +
        "    vec4 col = texelFetch(uColorTex, pix, 0);\n" +
        "    float depth = clamp(texelFetch(uDepthTex, pix, 0).r, 0.0, 1.0);\n" +
        "    vec2 currNdc = ((vec2(pix) + vec2(0.5)) / max(vec2(1.0), uRenderSize)) * 2.0 - 1.0;\n" +
        "    float zNdc = depth * 2.0 - 1.0;\n" +
        "    vec4 currClip = vec4(currNdc, zNdc, 1.0);\n" +
        "    vec4 prevClip = (depth >= 0.99995) ? (uClipToPrevClipRot * currClip) : (uClipToPrevClip * currClip);\n" +
        "    vec2 mvPixels = vec2(0.0);\n" +
        "    if (prevClip.w > 0.0001) {\n" +
        "        vec2 prevNdc = prevClip.xy / prevClip.w;\n" +
        "        mvPixels = (prevNdc - currNdc) * (0.5 * uRenderSize);\n" +
        "    }\n" +
        "    mvPixels = clamp(mvPixels, -uRenderSize, uRenderSize);\n" +
        "    outColor = vec4(col.rgb, 1.0);\n" +
        "    outDepth = vec4(depth, depth, depth, 1.0);\n" +
        "    outMotionVec = vec4(mvPixels.x, mvPixels.y, 0.0, 1.0);\n" +
        "}\n";

    private static final String FRAG_COMPOSITE_RCAS =
        "#version 150 core\n" +
        "in vec2 vUv;\n" +
        "uniform sampler2D uCurrentTex;\n" +
        "uniform sampler2D uHistoryTex;\n" +
        "uniform sampler2D uMvTex;\n" +
        "uniform sampler2D uDepthTex;\n" +
        "uniform vec2 uRenderSize;\n" +
        "uniform vec2 uOutSize;\n" +
        "uniform float uSharpness;\n" +
        "uniform int uCrispMode;\n" +
        "uniform int uFarHorizonCrisp;\n" +
        "uniform float uFrameGenBlend;\n" +
        "out vec4 fragColor;\n" +
        "void main() {\n" +
        "    vec2 texel = 1.0 / max(vec2(1.0), uOutSize);\n" +
        "    vec3 c = texture(uCurrentTex, vUv).rgb;\n" +
        "    vec3 n = texture(uCurrentTex, vUv + vec2(0.0, -texel.y)).rgb;\n" +
        "    vec3 s = texture(uCurrentTex, vUv + vec2(0.0,  texel.y)).rgb;\n" +
        "    vec3 w = texture(uCurrentTex, vUv + vec2(-texel.x, 0.0)).rgb;\n" +
        "    vec3 e = texture(uCurrentTex, vUv + vec2( texel.x, 0.0)).rgb;\n" +
        "    vec3 bMin = min(c, min(min(n, s), min(w, e)));\n" +
        "    vec3 bMax = max(c, max(max(n, s), max(w, e)));\n" +
        "    float depth = texture(uDepthTex, vUv).r;\n" +
        "    float farMask = (uFarHorizonCrisp != 0 && depth < 0.99995) ? smoothstep(0.91, 0.997, depth) : 0.0;\n" +
        "    float effSharpness = uSharpness + (uCrispMode != 0 ? 0.08 : 0.0) + farMask * 0.24;\n" +
        "    if (effSharpness > 0.005) {\n" +
        "        vec3 avg = 0.25 * (n + s + w + e);\n" +
        "        vec3 diff = c - avg;\n" +
        "        float contrast = max(max(bMax.r - bMin.r, bMax.g - bMin.g), bMax.b - bMin.b);\n" +
        "        float weight = clamp(effSharpness * 0.42 * (1.0 - contrast * 0.45), 0.0, 0.36);\n" +
        "        c = clamp(c + diff * weight, bMin, bMax);\n" +
        "    }\n" +
        "    if (uFrameGenBlend > 0.01) {\n" +
        "        vec2 mvPixels = texture(uMvTex, vUv).xy;\n" +
        "        float mvSpeed = length(mvPixels);\n" +
        "        if (mvSpeed < 20.0) {\n" +
        "            vec2 mvUv = mvPixels / max(vec2(1.0), uRenderSize);\n" +
        "            vec2 prevUv = clamp(vUv + mvUv, vec2(0.001), vec2(0.999));\n" +
        "            vec3 prev = clamp(texture(uHistoryTex, prevUv).rgb, bMin, bMax);\n" +
        "            float speedAtten = clamp(1.0 - mvSpeed * 0.04, 0.25, 1.0) * (1.0 - farMask * 0.5);\n" +
        "            c = mix(c, prev, clamp(uFrameGenBlend * speedAtten, 0.0, 0.20));\n" +
        "        }\n" +
        "    }\n" +
        "    fragColor = vec4(c, 1.0);\n" +
        "}\n";

    private static final String FRAG_FALLBACK_UPSCALE =
        "#version 150 core\n" +
        "in vec2 vUv;\n" +
        "uniform sampler2D uColorTex;\n" +
        "uniform sampler2D uHistoryTex;\n" +
        "uniform sampler2D uMvTex;\n" +
        "uniform sampler2D uDepthTex;\n" +
        "uniform vec2 uUvScale;\n" +
        "uniform vec2 uRenderSize;\n" +
        "uniform vec2 uOutSize;\n" +
        "uniform float uSharpness;\n" +
        "uniform int uFarHorizonCrisp;\n" +
        "uniform int uReset;\n" +
        "out vec4 fragColor;\n" +
        "void main() {\n" +
        "    vec2 srcUv = clamp(vUv * uUvScale, vec2(0.0005), uUvScale - vec2(0.0005));\n" +
        "    vec2 invSrc = 1.0 / max(vec2(1.0), uRenderSize);\n" +
        "    vec2 samplePos = srcUv * uRenderSize;\n" +
        "    vec2 texPos1 = floor(samplePos - 0.5) + 0.5;\n" +
        "    vec2 f = samplePos - texPos1;\n" +
        "    vec2 f2 = f * f;\n" +
        "    vec2 f3 = f2 * f;\n" +
        "    vec2 w0 = f * (-0.5 + f * (1.0 - 0.5 * f));\n" +
        "    vec2 w1 = 1.0 + f2 * (-2.5 + 1.5 * f);\n" +
        "    vec2 w2 = f * (0.5 + f * (2.0 - 1.5 * f));\n" +
        "    vec2 w3 = f2 * (-0.5 + 0.5 * f);\n" +
        "    vec2 w12 = w1 + w2;\n" +
        "    vec2 offset12 = w2 / max(vec2(0.0001), w12);\n" +
        "    vec2 texPos0 = texPos1 - 1.0;\n" +
        "    vec2 texPos3 = texPos1 + 2.0;\n" +
        "    vec2 texPos12 = texPos1 + offset12;\n" +
        "    texPos0  = clamp(texPos0  * invSrc, vec2(0.0005), vec2(0.9995));\n" +
        "    texPos3  = clamp(texPos3  * invSrc, vec2(0.0005), vec2(0.9995));\n" +
        "    texPos12 = clamp(texPos12 * invSrc, vec2(0.0005), vec2(0.9995));\n" +
        "    vec3 t0 = texture(uColorTex, vec2(texPos12.x, texPos0.y)).rgb;\n" +
        "    vec3 t1 = texture(uColorTex, vec2(texPos0.x,  texPos12.y)).rgb;\n" +
        "    vec3 t2 = texture(uColorTex, vec2(texPos12.x, texPos12.y)).rgb;\n" +
        "    vec3 t3 = texture(uColorTex, vec2(texPos3.x,  texPos12.y)).rgb;\n" +
        "    vec3 t4 = texture(uColorTex, vec2(texPos12.x, texPos3.y)).rgb;\n" +
        "    float wt0 = w12.x * w0.y;\n" +
        "    float wt1 = w0.x  * w12.y;\n" +
        "    float wt2 = w12.x * w12.y;\n" +
        "    float wt3 = w3.x  * w12.y;\n" +
        "    float wt4 = w12.x * w3.y;\n" +
        "    float wtSum = max(0.0001, wt0 + wt1 + wt2 + wt3 + wt4);\n" +
        "    vec3 easu = (t0 * wt0 + t1 * wt1 + t2 * wt2 + t3 * wt3 + t4 * wt4) / wtSum;\n" +
        "    vec3 c  = texture(uColorTex, srcUv).rgb;\n" +
        "    vec3 n  = texture(uColorTex, srcUv + vec2(0.0, -invSrc.y)).rgb;\n" +
        "    vec3 s  = texture(uColorTex, srcUv + vec2(0.0,  invSrc.y)).rgb;\n" +
        "    vec3 w  = texture(uColorTex, srcUv + vec2(-invSrc.x, 0.0)).rgb;\n" +
        "    vec3 e  = texture(uColorTex, srcUv + vec2( invSrc.x, 0.0)).rgb;\n" +
        "    vec3 boxMin = min(c, min(min(n, s), min(w, e)));\n" +
        "    vec3 boxMax = max(c, max(max(n, s), max(w, e)));\n" +
        "    vec3 upscaled = clamp(easu, boxMin, boxMax);\n" +
        "    float depth = texture(uDepthTex, srcUv).r;\n" +
        "    float farBoost = (uFarHorizonCrisp != 0 && depth < 0.99995) ? smoothstep(0.90, 0.997, depth) : 0.0;\n" +
        "    float sharpAmt = clamp(uSharpness * 0.40 + farBoost * 0.20, 0.0, 0.45);\n" +
        "    upscaled = clamp(upscaled + (upscaled - 0.25 * (n + s + w + e)) * sharpAmt, boxMin, boxMax);\n" +
        "    if (uReset == 0) {\n" +
        "        vec2 mvPixels = texture(uMvTex, vUv).xy;\n" +
        "        float mvSpeed = length(mvPixels);\n" +
        "        vec2 prevUv = vUv + (mvPixels * invSrc);\n" +
        "        if (prevUv.x >= 0.001 && prevUv.x <= 0.999 && prevUv.y >= 0.001 && prevUv.y <= 0.999 && mvSpeed < 24.0) {\n" +
        "            vec3 mean = (c + n + s + w + e) * 0.2;\n" +
        "            vec3 varSq = ((c-mean)*(c-mean) + (n-mean)*(n-mean) + (s-mean)*(s-mean) + (w-mean)*(w-mean) + (e-mean)*(e-mean)) * 0.2;\n" +
        "            vec3 sigma = sqrt(max(vec3(0.0), varSq)) * 1.15;\n" +
        "            vec3 clipMin = max(boxMin, mean - sigma);\n" +
        "            vec3 clipMax = min(boxMax, mean + sigma);\n" +
        "            vec3 hist = clamp(texture(uHistoryTex, prevUv).rgb, clipMin, clipMax);\n" +
        "            // Reduce temporal inertia when moving quickly or on distant horizon lines to prevent far smearing\n" +
        "            float temporalAlpha = 0.24 * clamp(1.0 - mvSpeed * 0.045, 0.0, 1.0) * (1.0 - farBoost * 0.65);\n" +
        "            upscaled = mix(upscaled, hist, temporalAlpha);\n" +
        "        }\n" +
        "    }\n" +
        "    fragColor = vec4(upscaled, 1.0);\n" +
        "}\n";

    private GlShaderManager() {
    }

    public static void ensureInitialized() {
        if (initialized) return;
        initialized = true;

        emptyVao = GL30.glGenVertexArrays();

        progMvExtract = createProgram(VERT_FULLSCREEN, FRAG_MV_EXTRACT, new String[]{"outColor", "outDepth", "outMotionVec"});
        uMvColorTex          = GL20.glGetUniformLocation(progMvExtract, "uColorTex");
        uMvDepthTex          = GL20.glGetUniformLocation(progMvExtract, "uDepthTex");
        uMvUvScale           = GL20.glGetUniformLocation(progMvExtract, "uUvScale");
        uMvRenderSize        = GL20.glGetUniformLocation(progMvExtract, "uRenderSize");
        uMvJitterUv          = GL20.glGetUniformLocation(progMvExtract, "uJitterUv");
        uMvClipToPrevClip    = GL20.glGetUniformLocation(progMvExtract, "uClipToPrevClip");
        uMvClipToPrevClipRot = GL20.glGetUniformLocation(progMvExtract, "uClipToPrevClipRot");

        progCompositeRcas = createProgram(VERT_FULLSCREEN, FRAG_COMPOSITE_RCAS, new String[]{"fragColor"});
        uCompCurrentTex      = GL20.glGetUniformLocation(progCompositeRcas, "uCurrentTex");
        uCompHistoryTex      = GL20.glGetUniformLocation(progCompositeRcas, "uHistoryTex");
        uCompMvTex           = GL20.glGetUniformLocation(progCompositeRcas, "uMvTex");
        uCompDepthTex        = GL20.glGetUniformLocation(progCompositeRcas, "uDepthTex");
        uCompRenderSize      = GL20.glGetUniformLocation(progCompositeRcas, "uRenderSize");
        uCompOutSize         = GL20.glGetUniformLocation(progCompositeRcas, "uOutSize");
        uCompSharpness       = GL20.glGetUniformLocation(progCompositeRcas, "uSharpness");
        uCompCrispMode       = GL20.glGetUniformLocation(progCompositeRcas, "uCrispMode");
        uCompFarHorizonCrisp = GL20.glGetUniformLocation(progCompositeRcas, "uFarHorizonCrisp");
        uCompFrameGenBlend   = GL20.glGetUniformLocation(progCompositeRcas, "uFrameGenBlend");

        progFallbackUpscale = createProgram(VERT_FULLSCREEN, FRAG_FALLBACK_UPSCALE, new String[]{"fragColor"});
        uFbColorTex        = GL20.glGetUniformLocation(progFallbackUpscale, "uColorTex");
        uFbHistoryTex      = GL20.glGetUniformLocation(progFallbackUpscale, "uHistoryTex");
        uFbMvTex           = GL20.glGetUniformLocation(progFallbackUpscale, "uMvTex");
        uFbDepthTex        = GL20.glGetUniformLocation(progFallbackUpscale, "uDepthTex");
        uFbUvScale         = GL20.glGetUniformLocation(progFallbackUpscale, "uUvScale");
        uFbRenderSize      = GL20.glGetUniformLocation(progFallbackUpscale, "uRenderSize");
        uFbOutSize         = GL20.glGetUniformLocation(progFallbackUpscale, "uOutSize");
        uFbSharpness       = GL20.glGetUniformLocation(progFallbackUpscale, "uSharpness");
        uFbFarHorizonCrisp = GL20.glGetUniformLocation(progFallbackUpscale, "uFarHorizonCrisp");
        uFbReset           = GL20.glGetUniformLocation(progFallbackUpscale, "uReset");
    }

    public static void runMvExtractPass(
        int srcColorTex, int srcDepthTex,
        float uvScaleX, float uvScaleY,
        int renderW, int renderH,
        float jitterX, float jitterY,
        Matrix4 clipToPrevClip,
        Matrix4 clipToPrevClipRot
    ) {
        ensureInitialized();
        GL20.glUseProgram(progMvExtract);
        GL20.glUniform1i(uMvColorTex, 0);
        GL20.glUniform1i(uMvDepthTex, 1);
        GL20.glUniform2f(uMvUvScale, uvScaleX, uvScaleY);
        GL20.glUniform2f(uMvRenderSize, (float) renderW, (float) renderH);
        GL20.glUniform2f(uMvJitterUv, jitterX / Math.max(1.0f, renderW), jitterY / Math.max(1.0f, renderH));

        clipToPrevClip.toBuffer(MAT_BUF_FULL);
        GL20.glUniformMatrix4fv(uMvClipToPrevClip, false, MAT_BUF_FULL);

        clipToPrevClipRot.toBuffer(MAT_BUF_ROT);
        GL20.glUniformMatrix4fv(uMvClipToPrevClipRot, false, MAT_BUF_ROT);

        GL33.glBindSampler(0, 0);
        GL33.glBindSampler(1, 0);

        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, srcColorTex);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);

        GL13.glActiveTexture(GL13.GL_TEXTURE1);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, srcDepthTex);

        GL30.glBindVertexArray(emptyVao);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
    }

    public static void runCompositeRcasPass(
        int currentOutTex, int historyTex, int mvTex, int depthTex,
        int renderW, int renderH,
        int outW, int outH,
        float sharpness, boolean crispMode, boolean farHorizonCrisp, float frameGenBlend
    ) {
        ensureInitialized();
        GL20.glUseProgram(progCompositeRcas);
        GL20.glUniform1i(uCompCurrentTex, 0);
        GL20.glUniform1i(uCompHistoryTex, 1);
        GL20.glUniform1i(uCompMvTex, 2);
        GL20.glUniform1i(uCompDepthTex, 3);
        GL20.glUniform2f(uCompRenderSize, (float) renderW, (float) renderH);
        GL20.glUniform2f(uCompOutSize, (float) outW, (float) outH);
        GL20.glUniform1f(uCompSharpness, sharpness);
        GL20.glUniform1i(uCompCrispMode, crispMode ? 1 : 0);
        GL20.glUniform1i(uCompFarHorizonCrisp, farHorizonCrisp ? 1 : 0);
        GL20.glUniform1f(uCompFrameGenBlend, frameGenBlend);

        GL33.glBindSampler(0, 0);
        GL33.glBindSampler(1, 0);
        GL33.glBindSampler(2, 0);
        GL33.glBindSampler(3, 0);

        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, currentOutTex);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);

        GL13.glActiveTexture(GL13.GL_TEXTURE1);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, historyTex);
        GL13.glActiveTexture(GL13.GL_TEXTURE2);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, mvTex);
        GL13.glActiveTexture(GL13.GL_TEXTURE3);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, depthTex);

        GL30.glBindVertexArray(emptyVao);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
    }

    public static void runFallbackUpscalePass(
        int srcColorTex, int historyTex, int mvTex, int depthTex,
        float uvScaleX, float uvScaleY,
        int renderW, int renderH,
        int outW, int outH,
        float sharpness, boolean farHorizonCrisp, boolean reset
    ) {
        ensureInitialized();
        GL20.glUseProgram(progFallbackUpscale);
        GL20.glUniform1i(uFbColorTex, 0);
        GL20.glUniform1i(uFbHistoryTex, 1);
        GL20.glUniform1i(uFbMvTex, 2);
        GL20.glUniform1i(uFbDepthTex, 3);
        GL20.glUniform2f(uFbUvScale, uvScaleX, uvScaleY);
        GL20.glUniform2f(uFbRenderSize, (float) renderW, (float) renderH);
        GL20.glUniform2f(uFbOutSize, (float) outW, (float) outH);
        GL20.glUniform1f(uFbSharpness, sharpness);
        GL20.glUniform1i(uFbFarHorizonCrisp, farHorizonCrisp ? 1 : 0);
        GL20.glUniform1i(uFbReset, reset ? 1 : 0);

        GL33.glBindSampler(0, 0);
        GL33.glBindSampler(1, 0);
        GL33.glBindSampler(2, 0);
        GL33.glBindSampler(3, 0);

        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, srcColorTex);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);

        GL13.glActiveTexture(GL13.GL_TEXTURE1);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, historyTex);
        GL13.glActiveTexture(GL13.GL_TEXTURE2);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, mvTex);
        GL13.glActiveTexture(GL13.GL_TEXTURE3);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, depthTex);

        GL30.glBindVertexArray(emptyVao);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
    }

    private static int createProgram(String vsSource, String fsSource, String[] fragOutputs) {
        int vs = compileShader(GL20.GL_VERTEX_SHADER, vsSource);
        int fs = compileShader(GL20.GL_FRAGMENT_SHADER, fsSource);
        int prog = GL20.glCreateProgram();
        GL20.glAttachShader(prog, vs);
        GL20.glAttachShader(prog, fs);
        if (fragOutputs != null) {
            for (int i = 0; i < fragOutputs.length; i++) {
                GL30.glBindFragDataLocation(prog, i, fragOutputs[i]);
            }
        }
        GL20.glLinkProgram(prog);
        GL20.glDeleteShader(vs);
        GL20.glDeleteShader(fs);
        return prog;
    }

    private static int compileShader(int type, String source) {
        int sh = GL20.glCreateShader(type);
        GL20.glShaderSource(sh, source);
        GL20.glCompileShader(sh);
        return sh;
    }
}
