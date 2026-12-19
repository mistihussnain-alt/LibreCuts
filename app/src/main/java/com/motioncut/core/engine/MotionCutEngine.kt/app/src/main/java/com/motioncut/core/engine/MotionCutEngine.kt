package com.motioncut.core.engine

import android.opengl.Matrix

data class MotionCubicBezier(
    val x1: Float = 0f,
    val y1: Float = 0f,
    val x2: Float = 1f,
    val y2: Float = 1f
) {
    fun value(t: Float): Float {
        if (t <= 0f) return 0f
        if (t >= 1f) return 1f
        var lo = 0f
        var hi = 1f
        repeat(14) {
            val mid = (lo + hi) * 0.5f
            if (cubic(mid, x1, x2) < t) lo = mid else hi = mid
        }
        return cubic((lo + hi) * 0.5f, y1, y2)
    }

    private fun cubic(t: Float, p1: Float, p2: Float): Float {
        val u = 1f - t
        return 3f * u * u * t * p1 + 3f * u * t * t * p2 + t * t * t
    }

    companion object {
        val Linear = MotionCubicBezier(0f, 0f, 1f, 1f)
        val EaseInOut = MotionCubicBezier(0.42f, 0f, 0.58f, 1f)
        val EaseOut = MotionCubicBezier(0f, 0f, 0.58f, 1f)
    }
}

data class MotionKeyframe<T>(
    val timeUs: Long,
    val value: T,
    val easing: MotionCubicBezier = MotionCubicBezier.Linear
)

class MotionAnimatedProperty<T>(
    val defaultValue: T,
    private val lerp: (T, T, Float) -> T
) {
    private val keys = ArrayList<MotionKeyframe<T>>()

    fun keyframes(): List<MotionKeyframe<T>> = keys.toList()

    fun setKeyframe(keyframe: MotionKeyframe<T>) {
        keys.removeAll { it.timeUs == keyframe.timeUs }
        keys.add(keyframe)
        keys.sortBy { it.timeUs }
    }

    fun removeKeyframeAt(timeUs: Long) {
        keys.removeAll { it.timeUs == timeUs }
    }

    fun valueAt(timeUs: Long): T {
        if (keys.isEmpty()) return defaultValue
        if (timeUs <= keys.first().timeUs) return keys.first().value
        if (timeUs >= keys.last().timeUs) return keys.last().value

        for (i in 0 until keys.size - 1) {
            val a = keys[i]
            val b = keys[i + 1]
            if (timeUs in a.timeUs..b.timeUs) {
                val span = (b.timeUs - a.timeUs).toFloat()
                val raw = if (span <= 0f) 1f else (timeUs - a.timeUs) / span
                return lerp(a.value, b.value, b.easing.value(raw))
            }
        }
        return keys.last().value
    }
}

data class MotionVec3(val x: Float = 0f, val y: Float = 0f, val z: Float = 0f) {
    companion object {
        val Zero = MotionVec3(0f, 0f, 0f)
        val One = MotionVec3(1f, 1f, 1f)
    }
}

fun lerpFloat(a: Float, b: Float, t: Float): Float = a + (b - a) * t

fun lerpVec3(a: MotionVec3, b: MotionVec3, t: Float): MotionVec3 = MotionVec3(
    lerpFloat(a.x, b.x, t),
    lerpFloat(a.y, b.y, t),
    lerpFloat(a.z, b.z, t)
)

data class MotionTransform(
    val position: MotionAnimatedProperty<MotionVec3> = MotionAnimatedProperty(MotionVec3.Zero, ::lerpVec3),
    val scale: MotionAnimatedProperty<MotionVec3> = MotionAnimatedProperty(MotionVec3.One, ::lerpVec3),
    val rotationZ: MotionAnimatedProperty<Float> = MotionAnimatedProperty(0f, ::lerpFloat),
    val anchor: MotionAnimatedProperty<MotionVec3> = MotionAnimatedProperty(MotionVec3.Zero, ::lerpVec3)
)

enum class MotionLayerType {
    VIDEO, IMAGE, AUDIO, TEXT, SHAPE, NULL, CAMERA, ADJUSTMENT
}

data class MotionLayerNode(
    val id: String,
    val parentId: String? = null,
    val type: MotionLayerType,
    val startUs: Long,
    val endUs: Long,
    val zOrder: Int = 0,
    val transform: MotionTransform = MotionTransform(),
    val opacity: MotionAnimatedProperty<Float> = MotionAnimatedProperty(1f, ::lerpFloat)
)

data class MotionProject(
    val width: Int = 1920,
    val height: Int = 1080,
    val frameRate: Int = 30,
    val layers: List<MotionLayerNode> = emptyList()
)

data class MotionResolvedLayer(
    val node: MotionLayerNode,
    val worldMatrix: FloatArray,
    val opacity: Float
)

class MotionFrameEvaluator(private val project: MotionProject) {
    private val byId = project.layers.associateBy { it.id }

    fun resolve(timeUs: Long): List<MotionResolvedLayer> =
        project.layers.asSequence()
            .filter { timeUs >= it.startUs && timeUs < it.endUs }
            .map { node ->
                val world = FloatArray(16)
                worldMatrix(node, timeUs, world)
                MotionResolvedLayer(node, world, node.opacity.valueAt(timeUs))
            }
            .sortedBy { it.node.zOrder }
            .toList()

    private fun worldMatrix(node: MotionLayerNode, timeUs: Long, out: FloatArray) {
        val local = FloatArray(16)
        localMatrix(node.transform, timeUs, local)

        val parent = node.parentId?.let { byId[it] }
        if (parent == null) {
            System.arraycopy(local, 0, out, 0, 16)
        } else {
            val parentWorld = FloatArray(16)
            worldMatrix(parent, timeUs, parentWorld)
            Matrix.multiplyMM(out, 0, parentWorld, 0, local, 0)
        }
    }

    private fun localMatrix(t: MotionTransform, timeUs: Long, out: FloatArray) {
        val p = t.position.valueAt(timeUs)
        val s = t.scale.valueAt(timeUs)
        val r = t.rotationZ.valueAt(timeUs)
        val a = t.anchor.valueAt(timeUs)

        Matrix.setIdentityM(out, 0)
        Matrix.translateM(out, 0, p.x, p.y, p.z)
        Matrix.rotateM(out, 0, r, 0f, 0f, 1f)
        Matrix.scaleM(out, 0, s.x, s.y, s.z)
        Matrix.translateM(out, 0, -a.x, -a.y, -a.z)
    }
}
