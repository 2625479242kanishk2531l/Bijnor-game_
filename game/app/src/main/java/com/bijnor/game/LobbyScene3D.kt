package com.bijnor.game

import android.opengl.GLES30 as GL
import android.opengl.Matrix
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Full 3D tactical lobby environment rendered behind the lobby character:
 * - Dynamic 3D sky dome with golden-hour sun, drifting fbm clouds & mountain atmospheric depth
 * - Procedural displaced terrain with rolling outer hills & a paved tactical courtyard
 * - Elevated multi-tier metallic hero pedestal with glowing trim ring & soft contact shadow
 * - 3D crates, oil drums, sandbag/concrete barriers, stylized pine trees & floodlight towers
 *   placed strictly outside the camera orbit radius (>= 8.8 m) so 360-degree camera orbiting never clips
 * - Animated floating golden embers in 3D space
 */
class LobbyScene3D {
    private class Mesh(val vao: Int, val count: Int)

    private var ready = false
    private var skyProg = 0; private var skyVao = 0
    private var uSkyInv = 0; private var uSkyEye = 0; private var uSkyTime = 0

    private var worldProg = 0
    private var uVP = 0; private var uModel = 0; private var uEye = 0; private var uTime = 0; private var uMode = 0

    private var fxProg = 0
    private var uFxVP = 0; private var uFxTime = 0; private var uFxFeet = 0

    private var terrainMesh: Mesh? = null
    private var propsMesh: Mesh? = null
    private var ringMesh: Mesh? = null
    private var shadowMesh: Mesh? = null
    private var sparkVao = 0; private var sparkCount = 0

    private val inv = FloatArray(16)
    private val model = FloatArray(16)
    private val ident = FloatArray(16)

    private fun compile(type: Int, src: String): Int {
        val s = GL.glCreateShader(type); GL.glShaderSource(s, src); GL.glCompileShader(s)
        val ok = IntArray(1); GL.glGetShaderiv(s, GL.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) { android.util.Log.e("LobbyScene3D", GL.glGetShaderInfoLog(s)); return 0 }
        return s
    }

    private fun program(vs: String, fs: String): Int {
        val v = compile(GL.GL_VERTEX_SHADER, vs); val f = compile(GL.GL_FRAGMENT_SHADER, fs)
        if (v == 0 || f == 0) return 0
        val p = GL.glCreateProgram(); GL.glAttachShader(p, v); GL.glAttachShader(p, f); GL.glLinkProgram(p)
        val ok = IntArray(1); GL.glGetProgramiv(p, GL.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) { android.util.Log.e("LobbyScene3D", GL.glGetProgramInfoLog(p)); return 0 }
        return p
    }

    fun init() {
        ready = false
        Matrix.setIdentityM(ident, 0)
        skyProg = program(SKY_VS, SKY_FS)
        worldProg = program(WORLD_VS, WORLD_FS)
        fxProg = program(FX_VS, FX_FS)
        if (skyProg == 0 || worldProg == 0 || fxProg == 0) return

        uSkyInv = GL.glGetUniformLocation(skyProg, "uInv")
        uSkyEye = GL.glGetUniformLocation(skyProg, "uEye")
        uSkyTime = GL.glGetUniformLocation(skyProg, "uT")

        uVP = GL.glGetUniformLocation(worldProg, "uVP")
        uModel = GL.glGetUniformLocation(worldProg, "uModel")
        uEye = GL.glGetUniformLocation(worldProg, "uEye")
        uTime = GL.glGetUniformLocation(worldProg, "uT")
        uMode = GL.glGetUniformLocation(worldProg, "uMode")

        uFxVP = GL.glGetUniformLocation(fxProg, "uVP")
        uFxTime = GL.glGetUniformLocation(fxProg, "uT")
        uFxFeet = GL.glGetUniformLocation(fxProg, "uFeetY")

        val sv = IntArray(1); GL.glGenVertexArrays(1, sv, 0); skyVao = sv[0]

        terrainMesh = buildTerrain()
        propsMesh = buildProps()
        ringMesh = buildGlowRing()
        shadowMesh = buildShadowDisc()
        buildSparks()
        ready = true
    }

    fun draw(vp: FloatArray, ex: Float, ey: Float, ez: Float, feetY: Float, time: Float) {
        if (!ready) return
        // 1. 3D Sky Dome (behind everything)
        if (Matrix.invertM(inv, 0, vp, 0)) {
            GL.glDisable(GL.GL_DEPTH_TEST); GL.glDepthMask(false); GL.glDisable(GL.GL_CULL_FACE); GL.glDisable(GL.GL_BLEND)
            GL.glUseProgram(skyProg)
            GL.glUniformMatrix4fv(uSkyInv, 1, false, inv, 0)
            GL.glUniform3f(uSkyEye, ex, ey, ez)
            GL.glUniform1f(uSkyTime, time)
            GL.glBindVertexArray(skyVao); GL.glDrawArrays(GL.GL_TRIANGLES, 0, 3); GL.glBindVertexArray(0)
            GL.glDepthMask(true); GL.glEnable(GL.GL_DEPTH_TEST)
        }

        // 2. 3D Ground, Pedestal & Perimeter Tactical Props (anchored at y = feetY)
        Matrix.setIdentityM(model, 0)
        Matrix.translateM(model, 0, 0f, feetY, 0f)
        GL.glEnable(GL.GL_DEPTH_TEST); GL.glDepthMask(true); GL.glDisable(GL.GL_CULL_FACE); GL.glDisable(GL.GL_BLEND)
        GL.glUseProgram(worldProg)
        GL.glUniformMatrix4fv(uVP, 1, false, vp, 0)
        GL.glUniformMatrix4fv(uModel, 1, false, model, 0)
        GL.glUniform3f(uEye, ex, ey, ez)
        GL.glUniform1f(uTime, time)

        terrainMesh?.let { m ->
            GL.glUniform1i(uMode, 0)
            GL.glBindVertexArray(m.vao); GL.glDrawElements(GL.GL_TRIANGLES, m.count, GL.GL_UNSIGNED_INT, 0)
        }
        propsMesh?.let { m ->
            GL.glUniform1i(uMode, 1)
            GL.glBindVertexArray(m.vao); GL.glDrawElements(GL.GL_TRIANGLES, m.count, GL.GL_UNSIGNED_INT, 0)
        }
        ringMesh?.let { m ->
            GL.glUniform1i(uMode, 2)
            GL.glBindVertexArray(m.vao); GL.glDrawElements(GL.GL_TRIANGLES, m.count, GL.GL_UNSIGNED_INT, 0)
        }

        // 3. Soft contact shadow right under character boots on the pedestal
        shadowMesh?.let { m ->
            GL.glEnable(GL.GL_BLEND); GL.glBlendFunc(GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA); GL.glDepthMask(false)
            GL.glUniform1i(uMode, 3)
            GL.glBindVertexArray(m.vao); GL.glDrawElements(GL.GL_TRIANGLES, m.count, GL.GL_UNSIGNED_INT, 0)
            GL.glDepthMask(true); GL.glDisable(GL.GL_BLEND)
        }

        // 4. Floating 3D embers/sparks around the courtyard
        if (sparkVao != 0 && sparkCount > 0) {
            GL.glEnable(GL.GL_BLEND); GL.glBlendFunc(GL.GL_SRC_ALPHA, GL.GL_ONE); GL.glDepthMask(false)
            GL.glUseProgram(fxProg)
            GL.glUniformMatrix4fv(uFxVP, 1, false, vp, 0)
            GL.glUniform1f(uFxTime, time)
            GL.glUniform1f(uFxFeet, feetY)
            GL.glBindVertexArray(sparkVao); GL.glDrawArrays(GL.GL_POINTS, 0, sparkCount)
            GL.glBindVertexArray(0)
            GL.glDepthMask(true); GL.glDisable(GL.GL_BLEND)
        }
        GL.glBindVertexArray(0)
    }

    // ---------------------------------------------------------------- Geometry Builders
    // Vertex format: pos(3), normal(3), color(3), matKind(1) = 10 floats (40 bytes)
    private class GeomBuilder {
        val v = ArrayList<Float>(16384)
        val ix = ArrayList<Int>(24576)

        fun vert(x: Float, y: Float, z: Float, nx: Float, ny: Float, nz: Float, r: Float, g: Float, b: Float, mat: Float): Int {
            val id = v.size / 10
            v.add(x); v.add(y); v.add(z)
            val nl = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-5f)
            v.add(nx / nl); v.add(ny / nl); v.add(nz / nl)
            v.add(r); v.add(g); v.add(b); v.add(mat)
            return id
        }

        fun tri(a: Int, b: Int, c: Int) { ix.add(a); ix.add(b); ix.add(c) }

        fun quad(a: Int, b: Int, c: Int, d: Int) { tri(a, b, c); tri(a, c, d) }

        fun box(cx: Float, cy: Float, cz: Float, sx: Float, sy: Float, sz: Float, yaw: Float,
                r: Float, g: Float, b: Float, mat: Float) {
            val hx = sx * 0.5f; val hy = sy * 0.5f; val hz = sz * 0.5f
            val cyaw = cos(yaw); val syaw = sin(yaw)
            fun tx(lx: Float, lz: Float) = cx + lx * cyaw - lz * syaw
            fun tz(lx: Float, lz: Float) = cz + lx * syaw + lz * cyaw
            fun nxr(nx: Float, nz: Float) = nx * cyaw - nz * syaw
            fun nzr(nx: Float, nz: Float) = nx * syaw + nz * cyaw

            fun face(p0: FloatArray, p1: FloatArray, p2: FloatArray, p3: FloatArray, nx: Float, ny: Float, nz: Float, shade: Float) {
                val fnx = nxr(nx, nz); val fnz = nzr(nx, nz)
                val i0 = vert(tx(p0[0], p0[2]), cy + p0[1], tz(p0[0], p0[2]), fnx, ny, fnz, r * shade, g * shade, b * shade, mat)
                val i1 = vert(tx(p1[0], p1[2]), cy + p1[1], tz(p1[0], p1[2]), fnx, ny, fnz, r * shade, g * shade, b * shade, mat)
                val i2 = vert(tx(p2[0], p2[2]), cy + p2[1], tz(p2[0], p2[2]), fnx, ny, fnz, r * shade, g * shade, b * shade, mat)
                val i3 = vert(tx(p3[0], p3[2]), cy + p3[1], tz(p3[0], p3[2]), fnx, ny, fnz, r * shade, g * shade, b * shade, mat)
                quad(i0, i1, i2, i3)
            }
            face(floatArrayOf(-hx, hy, -hz), floatArrayOf(hx, hy, -hz), floatArrayOf(hx, hy, hz), floatArrayOf(-hx, hy, hz), 0f, 1f, 0f, 1.05f)
            face(floatArrayOf(-hx, -hy, hz), floatArrayOf(hx, -hy, hz), floatArrayOf(hx, -hy, -hz), floatArrayOf(-hx, -hy, -hz), 0f, -1f, 0f, 0.72f)
            face(floatArrayOf(-hx, -hy, hz), floatArrayOf(hx, -hy, hz), floatArrayOf(hx, hy, hz), floatArrayOf(-hx, hy, hz), 0f, 0f, 1f, 0.94f)
            face(floatArrayOf(hx, -hy, -hz), floatArrayOf(-hx, -hy, -hz), floatArrayOf(-hx, hy, -hz), floatArrayOf(hx, hy, -hz), 0f, 0f, -1f, 0.88f)
            face(floatArrayOf(hx, -hy, hz), floatArrayOf(hx, -hy, -hz), floatArrayOf(hx, hy, -hz), floatArrayOf(hx, hy, hz), 1f, 0f, 0f, 0.92f)
            face(floatArrayOf(-hx, -hy, -hz), floatArrayOf(-hx, -hy, hz), floatArrayOf(-hx, hy, hz), floatArrayOf(-hx, hy, -hz), -1f, 0f, 0f, 0.85f)
        }

        fun frustum(cx: Float, y0: Float, cz: Float, r0: Float, r1: Float, h: Float, seg: Int,
                    red: Float, grn: Float, blu: Float, mat: Float, phase: Float = 0f, capTop: Boolean = true) {
            val sideStart = v.size / 10
            for (k in 0..seg) {
                val a = phase + k * (2f * PI.toFloat() / seg)
                val ca = cos(a); val sa = sin(a)
                val sl = r0 - r1
                val ny = sl / max(0.05f, h)
                vert(cx + ca * r0, y0, cz + sa * r0, ca, ny, sa, red * 0.88f, grn * 0.88f, blu * 0.88f, mat)
                vert(cx + ca * r1, y0 + h, cz + sa * r1, ca, ny, sa, red * 1.04f, grn * 1.04f, blu * 1.04f, mat)
            }
            for (k in 0 until seg) {
                val b = sideStart + k * 2
                quad(b, b + 1, b + 3, b + 2)
            }
            if (capTop && r1 > 0.005f) {
                val c = vert(cx, y0 + h, cz, 0f, 1f, 0f, red * 1.08f, grn * 1.08f, blu * 1.08f, mat)
                val ring = v.size / 10
                for (k in 0..seg) {
                    val a = phase + k * (2f * PI.toFloat() / seg)
                    vert(cx + cos(a) * r1, y0 + h, cz + sin(a) * r1, 0f, 1f, 0f, red, grn, blu, mat)
                }
                for (k in 0 until seg) tri(c, ring + k + 1, ring + k)
            }
        }

        fun upload(): Mesh {
            val va = v.toFloatArray(); val ia = ix.toIntArray()
            val vao = IntArray(1); GL.glGenVertexArrays(1, vao, 0); GL.glBindVertexArray(vao[0])
            val bufs = IntArray(2); GL.glGenBuffers(2, bufs, 0)
            val vb = ByteBuffer.allocateDirect(va.size * 4).order(ByteOrder.nativeOrder()); vb.asFloatBuffer().put(va)
            GL.glBindBuffer(GL.GL_ARRAY_BUFFER, bufs[0]); GL.glBufferData(GL.GL_ARRAY_BUFFER, va.size * 4, vb, GL.GL_STATIC_DRAW)
            val ib = ByteBuffer.allocateDirect(ia.size * 4).order(ByteOrder.nativeOrder()); ib.asIntBuffer().put(ia)
            GL.glBindBuffer(GL.GL_ELEMENT_ARRAY_BUFFER, bufs[1]); GL.glBufferData(GL.GL_ELEMENT_ARRAY_BUFFER, ia.size * 4, ib, GL.GL_STATIC_DRAW)
            val st = 40
            GL.glEnableVertexAttribArray(0); GL.glVertexAttribPointer(0, 3, GL.GL_FLOAT, false, st, 0)
            GL.glEnableVertexAttribArray(1); GL.glVertexAttribPointer(1, 3, GL.GL_FLOAT, false, st, 12)
            GL.glEnableVertexAttribArray(2); GL.glVertexAttribPointer(2, 3, GL.GL_FLOAT, false, st, 24)
            GL.glEnableVertexAttribArray(3); GL.glVertexAttribPointer(3, 1, GL.GL_FLOAT, false, st, 36)
            GL.glBindVertexArray(0)
            return Mesh(vao[0], ia.size)
        }
    }

    private fun terrainY(x: Float, z: Float): Float {
        val d = hypot(x, z)
        // Courtyard inside r < 14m sits cleanly below the hero pedestal (-0.18m)
        val base = -0.18f
        if (d <= 14.5f) return base
        val u = ((d - 14.5f) / 36f).coerceIn(0f, 1.8f)
        val hill = u * u * (
            3.2f * sin(x * 0.065f + 0.4f) * cos(z * 0.055f - 0.3f) +
            4.8f * (0.5f + 0.5f * sin(x * 0.032f - z * 0.038f + 1.1f)) +
            1.6f * sin(x * 0.14f + z * 0.11f)
        )
        // Ring of distant Bijnor ridge peaks along the horizon
        val ridge = ((d - 34f) / 48f).coerceIn(0f, 1f).let { it * it * (5.5f + 3.5f * sin(atan2Approx(z, x) * 5f + 0.8f)) }
        return base + hill + ridge
    }

    private fun atan2Approx(y: Float, x: Float): Float = kotlin.math.atan2(y, x)

    private fun buildTerrain(): Mesh {
        val g = GeomBuilder()
        val n = 90
        val half = 95f
        val step = (half * 2f) / n
        fun colAt(x: Float, z: Float, y: Float, ny: Float): FloatArray {
            val d = hypot(x, z)
            if (d < 12.2f) {
                // Tactical paved courtyard (slate/concrete with subtle hex/radial border)
                val ring = kotlin.math.abs(d - 5.4f) < 0.12f || kotlin.math.abs(d - 9.8f) < 0.14f
                val cross = (kotlin.math.abs(x) < 0.11f || kotlin.math.abs(z) < 0.11f) && d in 2.6f..9.8f
                return if (ring || cross) floatArrayOf(0.45f, 0.38f, 0.24f) else floatArrayOf(0.16f, 0.18f, 0.21f)
            }
            if (d < 15.0f) {
                // Dirt/gravel transition around courtyard perimeter
                val t = ((d - 12.2f) / 2.8f).coerceIn(0f, 1f)
                return floatArrayOf(0.16f + 0.12f * t, 0.18f + 0.12f * t, 0.21f - 0.03f * t)
            }
            // Lush Bijnor grass & rocky hill slopes
            val rock = ((1f - ny) * 3.8f).coerceIn(0f, 1f)
            val gr = floatArrayOf(0.17f + 0.05f * sin(x * 0.19f), 0.30f + 0.06f * cos(z * 0.17f), 0.14f)
            val rk = floatArrayOf(0.30f, 0.29f, 0.27f)
            return floatArrayOf(gr[0] + (rk[0] - gr[0]) * rock, gr[1] + (rk[1] - gr[1]) * rock, gr[2] + (rk[2] - gr[2]) * rock)
        }

        val grid = Array(n + 1) { IntArray(n + 1) }
        for (iz in 0..n) {
            for (ix in 0..n) {
                val x = -half + ix * step
                val z = -half + iz * step
                val y = terrainY(x, z)
                val eps = 0.65f
                val hx = terrainY(x + eps, z) - terrainY(x - eps, z)
                val hz = terrainY(x, z + eps) - terrainY(x, z - eps)
                val nx = -hx; val ny = 2f * eps; val nz = -hz
                val nl = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-5f)
                val nny = ny / nl
                val c = colAt(x, z, y, nny)
                val mat = if (hypot(x, z) < 13.4f) 0.0f else 1.0f
                grid[iz][ix] = g.vert(x, y, z, nx / nl, nny, nz / nl, c[0], c[1], c[2], mat)
            }
        }
        for (iz in 0 until n) {
            for (ix in 0 until n) {
                g.quad(grid[iz][ix], grid[iz][ix + 1], grid[iz + 1][ix + 1], grid[iz + 1][ix])
            }
        }
        return g.upload()
    }

    private fun buildProps(): Mesh {
        val g = GeomBuilder()
        // 1. Multi-tier Octagonal Tactical Hero Pedestal (top sits cleanly at y = 0.0 == feetY!)
        g.frustum(0f, -0.18f, 0f, 2.35f, 2.10f, 0.09f, 12, 0.13f, 0.15f, 0.19f, 2.0f, PI.toFloat() / 12f, true)
        g.frustum(0f, -0.09f, 0f, 1.78f, 1.62f, 0.09f, 12, 0.21f, 0.24f, 0.29f, 2.0f, PI.toFloat() / 12f, true)
        // Subtle radial accents / corner studs around pedestal base
        for (k in 0 until 8) {
            val a = k * PI.toFloat() / 4f
            g.box(cos(a) * 1.92f, -0.11f, sin(a) * 1.92f, 0.26f, 0.07f, 0.16f, -a, 0.34f, 0.36f, 0.40f, 2.0f)
        }

        // 2. Perimeter cover & props placed strictly outside r = 8.8m (camera orbits at r = 6.6m, so ZERO clipping!)
        val rnd = Random(202604)

        // Concrete Jersey barriers & sandbag walls around the courtyard
        val barrierAngles = floatArrayOf(0.45f, 1.15f, 2.05f, 2.75f, 3.65f, 4.35f, 5.20f, 5.85f)
        for (a in barrierAngles) {
            val r = 10.6f
            val bx = cos(a) * r; val bz = sin(a) * r
            val by = terrainY(bx, bz)
            g.box(bx, by + 0.38f, bz, 2.2f, 0.76f, 0.48f, -a + PI.toFloat() * 0.5f, 0.46f, 0.47f, 0.49f, 2.0f)
            g.box(bx, by + 0.12f, bz, 2.3f, 0.24f, 0.68f, -a + PI.toFloat() * 0.5f, 0.38f, 0.39f, 0.41f, 2.0f)
        }

        // Stacked tactical crates + fuel barrels at strategic spots around the courtyard
        data class Cluster(val a: Float, val r: Float, val yaw: Float)
        val clusters = listOf(
            Cluster(2.38f, 9.4f, 0.4f),
            Cluster(3.85f, 9.6f, -0.6f),
            Cluster(0.80f, 11.2f, 0.9f),
            Cluster(5.45f, 10.8f, -0.2f),
            Cluster(1.55f, 12.6f, 0.2f),
            Cluster(4.70f, 12.2f, -0.7f)
        )
        for ((idx, cl) in clusters.withIndex()) {
            val cx = cos(cl.a) * cl.r; val cz = sin(cl.a) * cl.r
            val gy = terrainY(cx, cz)
            // Main olive-drab / timber crate
            g.box(cx, gy + 0.46f, cz, 1.15f, 0.92f, 1.15f, cl.yaw, 0.34f, 0.37f, 0.24f, 3.0f)
            // Side crate
            val sx = cx + cos(cl.yaw) * 1.25f; val sz = cz + sin(cl.yaw) * 1.25f
            g.box(sx, terrainY(sx, sz) + 0.36f, sz, 0.85f, 0.72f, 0.85f, cl.yaw + 0.35f, 0.42f, 0.33f, 0.20f, 3.0f)
            if (idx % 2 == 0) {
                // Top stacked crate
                g.box(cx + 0.06f, gy + 1.22f, cz - 0.04f, 0.72f, 0.60f, 0.72f, cl.yaw + 0.42f, 0.46f, 0.37f, 0.22f, 3.0f)
            }
            // Fuel barrel nearby (alternating red & tactical blue)
            val bx = cx - cos(cl.yaw) * 1.05f; val bz = cz - sin(cl.yaw) * 1.05f
            val by = terrainY(bx, bz)
            val redBarrel = idx % 2 == 0
            val br = if (redBarrel) 0.72f else 0.16f
            val bg = if (redBarrel) 0.16f else 0.38f
            val bb = if (redBarrel) 0.14f else 0.66f
            g.frustum(bx, by, bz, 0.34f, 0.34f, 0.96f, 12, br, bg, bb, 2.0f)
            g.frustum(bx, by + 0.30f, bz, 0.355f, 0.355f, 0.05f, 12, br * 0.65f, bg * 0.65f, bb * 0.65f, 2.0f, capTop = false)
            g.frustum(bx, by + 0.64f, bz, 0.355f, 0.355f, 0.05f, 12, br * 0.65f, bg * 0.65f, bb * 0.65f, 2.0f, capTop = false)
        }

        // Tactical light poles around perimeter
        for (k in 0 until 4) {
            val a = 0.78f + k * (PI.toFloat() * 0.5f)
            val lx = cos(a) * 13.8f; val lz = sin(a) * 13.8f
            val ly = terrainY(lx, lz)
            g.frustum(lx, ly, lz, 0.11f, 0.07f, 4.8f, 8, 0.24f, 0.26f, 0.30f, 2.0f)
            g.box(lx, ly + 4.85f, lz, 0.52f, 0.18f, 0.30f, -a, 0.20f, 0.22f, 0.26f, 2.0f)
        }

        // Distant tactical watchtower & shelter silhouette in the back courtyard hills
        val wx = -14.5f; val wz = -22.5f; val wy = terrainY(wx, wz)
        for (px in intArrayOf(-1, 1)) for (pz in intArrayOf(-1, 1)) {
            g.box(wx + px * 1.1f, wy + 2.8f, wz + pz * 1.1f, 0.22f, 5.6f, 0.22f, 0f, 0.28f, 0.24f, 0.20f, 3.0f)
        }
        g.box(wx, wy + 4.4f, wz, 2.8f, 0.25f, 2.8f, 0f, 0.32f, 0.27f, 0.21f, 3.0f)
        g.box(wx, wy + 5.1f, wz, 2.7f, 1.1f, 2.7f, 0f, 0.26f, 0.28f, 0.24f, 2.0f)
        g.box(wx, wy + 6.4f, wz, 3.2f, 0.22f, 3.2f, 0f, 0.22f, 0.24f, 0.28f, 2.0f)

        // Pine trees & boulders across the rolling hills (r = 15.5m .. 48m)
        repeat(48) {
            val a = rnd.nextFloat() * 2f * PI.toFloat()
            val r = 15.8f + rnd.nextFloat() * 30f
            val tx = cos(a) * r; val tz = sin(a) * r
            if (hypot(tx - wx, tz - wz) < 4.5f) return@repeat
            val ty = terrainY(tx, tz) - 0.15f
            val sc = 0.85f + rnd.nextFloat() * 0.95f
            // Trunk
            g.frustum(tx, ty, tz, 0.22f * sc, 0.12f * sc, 2.2f * sc, 7, 0.28f, 0.19f, 0.12f, 3.0f)
            // Layered pine cones
            val gShade = 0.85f + rnd.nextFloat() * 0.30f
            g.frustum(tx, ty + 1.5f * sc, tz, 1.55f * sc, 0.18f * sc, 2.1f * sc, 9, 0.11f * gShade, 0.28f * gShade, 0.12f * gShade, 1.0f)
            g.frustum(tx, ty + 2.8f * sc, tz, 1.22f * sc, 0.12f * sc, 1.9f * sc, 9, 0.13f * gShade, 0.33f * gShade, 0.14f * gShade, 1.0f)
            g.frustum(tx, ty + 3.9f * sc, tz, 0.82f * sc, 0.04f * sc, 1.6f * sc, 8, 0.15f * gShade, 0.37f * gShade, 0.16f * gShade, 1.0f)
        }

        // Boulders
        repeat(24) {
            val a = rnd.nextFloat() * 2f * PI.toFloat()
            val r = 14.5f + rnd.nextFloat() * 24f
            val rx = cos(a) * r; val rz = sin(a) * r
            val ry = terrainY(rx, rz)
            val s = 0.6f + rnd.nextFloat() * 1.1f
            g.box(rx, ry + s * 0.32f, rz, s * 1.3f, s * 0.72f, s * 1.1f, rnd.nextFloat() * 3.14f, 0.34f, 0.35f, 0.33f, 2.0f)
        }
        return g.upload()
    }

    private fun buildGlowRing(): Mesh {
        val g = GeomBuilder()
        val seg = 64
        val rIn = 1.63f; val rOut = 1.71f; val y0 = -0.008f; val y1 = 0.005f
        for (k in 0..seg) {
            val a = k * 2f * PI.toFloat() / seg
            val ca = cos(a); val sa = sin(a)
            g.vert(ca * rIn, y1, sa * rIn, 0f, 1f, 0f, 1.0f, 0.78f, 0.22f, 4.0f)
            g.vert(ca * rOut, y0, sa * rOut, ca, 0.4f, sa, 0.18f, 0.82f, 1.0f, 4.0f)
        }
        for (k in 0 until seg) {
            val b = k * 2
            g.quad(b, b + 1, b + 3, b + 2)
        }
        return g.upload()
    }

    private fun buildShadowDisc(): Mesh {
        val g = GeomBuilder()
        val seg = 32
        val rad = 1.05f
        val c = g.vert(0f, 0.006f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1.0f)
        for (k in 0..seg) {
            val a = k * 2f * PI.toFloat() / seg
            g.vert(cos(a) * rad, 0.006f, sin(a) * rad, 0f, 1f, 0f, 0f, 0f, 0f, 0.0f)
        }
        for (k in 0 until seg) g.tri(c, 1 + k + 1, 1 + k)
        return g.upload()
    }

    private fun buildSparks() {
        val n = 72
        val rnd = Random(8811)
        val data = FloatArray(n * 4)
        for (i in 0 until n) {
            val a = rnd.nextFloat() * 2f * PI.toFloat()
            val r = 1.8f + rnd.nextFloat() * 9.5f
            data[i * 4] = cos(a) * r
            data[i * 4 + 1] = rnd.nextFloat() * 4.5f
            data[i * 4 + 2] = sin(a) * r
            data[i * 4 + 3] = rnd.nextFloat() * 6.283f
        }
        sparkCount = n
        val va = IntArray(1); GL.glGenVertexArrays(1, va, 0); sparkVao = va[0]
        GL.glBindVertexArray(sparkVao)
        val b = IntArray(1); GL.glGenBuffers(1, b, 0)
        val bb = ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder()); bb.asFloatBuffer().put(data)
        GL.glBindBuffer(GL.GL_ARRAY_BUFFER, b[0]); GL.glBufferData(GL.GL_ARRAY_BUFFER, data.size * 4, bb, GL.GL_STATIC_DRAW)
        GL.glEnableVertexAttribArray(0); GL.glVertexAttribPointer(0, 4, GL.GL_FLOAT, false, 16, 0)
        GL.glBindVertexArray(0)
    }

    companion object {
        private val SKY_VS = """#version 300 es
out vec2 vP;
void main(){
  vec2 p = vec2(gl_VertexID == 1 ? 3.0 : -1.0, gl_VertexID == 2 ? 3.0 : -1.0);
  vP = p; gl_Position = vec4(p, 1.0, 1.0);
}"""
        private val SKY_FS = """#version 300 es
precision highp float;
in vec2 vP; out vec4 o;
uniform mat4 uInv; uniform vec3 uEye; uniform float uT;
const vec3 SUN = normalize(vec3(-0.52, 0.34, -0.78));
float hs(vec2 p){ return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }
float ns(vec2 p){
  vec2 i = floor(p); vec2 f = fract(p); f = f * f * (3.0 - 2.0 * f);
  return mix(mix(hs(i), hs(i + vec2(1.0, 0.0)), f.x), mix(hs(i + vec2(0.0, 1.0)), hs(i + vec2(1.0, 1.0)), f.x), f.y);
}
float fbm(vec2 p){
  float a = 0.5; float s = 0.0;
  for(int k = 0; k < 4; k++){ s += a * ns(p); p = p * 2.05 + vec2(13.7, 7.3); a *= 0.5; }
  return s;
}
void main(){
  vec4 w = uInv * vec4(vP, 1.0, 1.0);
  vec3 d = normalize(w.xyz / w.w - uEye);
  float up = clamp(d.y, -0.2, 1.0);
  vec3 zen = vec3(0.07, 0.16, 0.38);
  vec3 mid = vec3(0.24, 0.42, 0.68);
  vec3 hor = vec3(0.76, 0.55, 0.44);
  vec3 col = mix(hor, mid, smoothstep(-0.02, 0.28, up));
  col = mix(col, zen, smoothstep(0.22, 0.88, up));
  float sd = max(dot(d, SUN), 0.0);
  col += vec3(1.0, 0.65, 0.32) * pow(sd, 5.0) * 0.42;
  col += vec3(1.0, 0.84, 0.56) * pow(sd, 48.0) * 0.55;
  col += vec3(1.0, 0.96, 0.84) * smoothstep(0.9982, 0.9994, sd) * 1.4;
  if(d.y > 0.005){
    vec2 p = d.xz / (d.y + 0.14) * 0.52 + vec2(uT * 0.012, uT * 0.005);
    float dn = fbm(p);
    float cl = smoothstep(0.47, 0.72, dn) * smoothstep(0.005, 0.16, d.y);
    if(cl > 0.001){
      float dn2 = fbm(p + SUN.xz * 0.08);
      float lit = clamp(0.68 + (dn - dn2) * 3.0, 0.35, 1.15);
      vec3 cc = mix(vec3(0.40, 0.38, 0.48), vec3(1.0, 0.88, 0.74), lit * 0.92);
      cc += vec3(1.0, 0.74, 0.45) * pow(sd, 7.0) * 0.35;
      col = mix(col, cc, cl * 0.90);
    }
  }
  o = vec4(clamp(col, 0.0, 1.0), 1.0);
}"""

        private val WORLD_VS = """#version 300 es
layout(location=0) in vec3 aPos;
layout(location=1) in vec3 aNor;
layout(location=2) in vec3 aCol;
layout(location=3) in float aMat;
uniform mat4 uVP; uniform mat4 uModel; uniform vec3 uEye;
out vec3 vN; out vec3 vCol; out vec3 vW; out float vD; out float vMat;
void main(){
  vec4 w = uModel * vec4(aPos, 1.0);
  vW = w.xyz;
  vN = mat3(uModel) * aNor;
  vCol = aCol;
  vMat = aMat;
  vD = distance(w.xyz, uEye);
  gl_Position = uVP * w;
}"""

        private val WORLD_FS = """#version 300 es
precision highp float;
in vec3 vN; in vec3 vCol; in vec3 vW; in float vD; in float vMat;
uniform vec3 uEye; uniform float uT; uniform int uMode;
out vec4 o;
const vec3 SUN = normalize(vec3(-0.52, 0.34, -0.78));
float hs(vec2 p){ p = fract(p * vec2(123.34, 456.21)); p += dot(p, p + 45.32); return fract(p.x * p.y); }
float vn(vec2 p){
  vec2 i = floor(p); vec2 f = fract(p); f = f * f * (3.0 - 2.0 * f);
  return mix(mix(hs(i), hs(i + vec2(1.0, 0.0)), f.x), mix(hs(i + vec2(0.0, 1.0)), hs(i + vec2(1.0, 1.0)), f.x), f.y);
}
void main(){
  if(uMode == 3){
    float r = clamp(vMat, 0.0, 1.0);
    o = vec4(0.02, 0.02, 0.04, r * 0.58);
    return;
  }
  if(uMode == 2){
    float pulse = 0.78 + 0.22 * sin(uT * 2.6);
    o = vec4(vCol * (1.25 * pulse), 1.0);
    return;
  }
  vec3 n = normalize(vN);
  if(!gl_FrontFacing) n = -n;
  vec3 V = normalize(uEye - vW);
  // Procedural micro-detail per surface type
  float detail = vn(vW.xz * 2.2) * 0.6 + vn(vW.xz * 7.5 + vW.y * 3.1) * 0.4;
  vec3 base = vCol * (0.86 + 0.28 * detail);
  if(vMat > 1.5 && vMat < 2.5){
    // Metallic/concrete edge sheen + micro grain
    float grain = vn(vW.xz * 12.0 + vW.y * 8.0);
    base *= 0.90 + 0.20 * grain;
  } else if(vMat > 2.5){
    // Wood plank striping
    float plank = sin((vW.y + vW.x * 0.3) * 26.0) * 0.08 + 0.96;
    base *= plank;
  }
  float diff = max(dot(n, SUN), 0.0);
  // Soft courtyard AO under pedestal rim & crates
  float rCenter = length(vW.xz);
  float pedAO = (vMat < 0.5) ? smoothstep(1.85, 2.9, rCenter) * 0.42 + 0.58 : 1.0;
  vec3 hemi = mix(vec3(0.24, 0.22, 0.20), vec3(0.48, 0.60, 0.85), 0.5 + 0.5 * n.y);
  vec3 sunC = vec3(1.0, 0.86, 0.66);
  vec3 R = reflect(-V, n);
  float specPow = (vMat > 1.5 && vMat < 2.5) ? 48.0 : 18.0;
  float specAmt = (vMat > 1.5 && vMat < 2.5) ? 0.32 : 0.08;
  float spec = pow(max(dot(R, SUN), 0.0), specPow) * specAmt;
  float fres = pow(1.0 - clamp(dot(V, n), 0.0, 1.0), 4.0) * 0.14;
  vec3 lit = base * (hemi * 0.68 + sunC * diff * 0.95) * pedAO + sunC * spec + vec3(0.75, 0.65, 0.55) * fres;
  // Blend distant hills softly into warm sunset horizon
  float fog = smoothstep(26.0, 88.0, vD);
  vec3 hor = vec3(0.68, 0.52, 0.46);
  vec3 col = mix(lit, hor, fog * 0.82);
  // ACES-inspired contrast finish
  col = (col * (2.51 * col + 0.03)) / (col * (2.43 * col + 0.59) + 0.14);
  o = vec4(clamp(col, 0.0, 1.0), 1.0);
}"""

        private val FX_VS = """#version 300 es
layout(location=0) in vec4 aData;
uniform mat4 uVP; uniform float uT; uniform float uFeetY;
out float vAlpha;
void main(){
  float ph = fract(aData.y * 0.22 + uT * 0.065 + aData.w * 0.15);
  float y = uFeetY + ph * 4.2;
  float drift = uT * 0.6 + aData.w;
  vec3 p = vec3(aData.x + sin(drift) * 0.35, y, aData.z + cos(drift * 0.8) * 0.35);
  vAlpha = sin(ph * 3.1415926) * 0.65;
  gl_Position = uVP * vec4(p, 1.0);
  gl_PointSize = 4.5 + 3.0 * sin(aData.w + uT * 2.0);
}"""

        private val FX_FS = """#version 300 es
precision mediump float;
in float vAlpha; out vec4 o;
void main(){
  vec2 c = gl_PointCoord * 2.0 - 1.0;
  float d = dot(c, c);
  if(d > 1.0) discard;
  float a = (1.0 - d) * (1.0 - d) * vAlpha;
  o = vec4(1.0, 0.72, 0.28, a);
}"""
    }
}
