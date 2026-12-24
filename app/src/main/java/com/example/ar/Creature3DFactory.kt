package com.example.ar

import android.content.Context
import android.util.Log
import androidx.compose.ui.graphics.Color
import com.example.game.DroneType
import com.example.game.EnemyAiAgent
import com.example.game.EnemyAiState
import com.google.android.filament.Engine
import com.google.android.filament.MaterialInstance
import com.google.android.filament.gltfio.Animator
import com.google.android.filament.gltfio.FilamentInstance
import dev.romainguy.kotlin.math.Float3
import io.github.sceneview.loaders.MaterialLoader
import io.github.sceneview.loaders.ModelLoader
import io.github.sceneview.math.Position
import io.github.sceneview.math.Rotation
import io.github.sceneview.math.Scale
import io.github.sceneview.math.Size
import io.github.sceneview.node.CubeNode
import io.github.sceneview.node.CylinderNode
import io.github.sceneview.node.ModelNode
import io.github.sceneview.node.Node
import io.github.sceneview.node.SphereNode
import kotlin.math.abs
import kotlin.math.sin

private const val CREATURE_FACTORY_TAG = "Creature3DFactory"
private const val MAX_ZOMBIE_POOL = 8
private const val MAX_LION_POOL = 4

class Creature3DRig(
    val rootNode: Node,
    val modelPivot: Node,
    val modelNode: ModelNode?,
    val animator: Animator?,
    val hpFillNode: Node,
    val hpFillMaterialNode: CubeNode,
    val statusRingNode: CylinderNode,
    val baseHeightMeters: Float,
    val hitCenterHeightMeters: Float,
    val hitRadiusMeters: Float,
    val isLion: Boolean,
    val modelPoolIndex: Int,
)

class CreatureMaterials(
    val hpGreen: MaterialInstance,
    val hpAmber: MaterialInstance,
    val hpRed: MaterialInstance,
    val hpBgDark: MaterialInstance,
    val shadowDisc: MaterialInstance,
    val ringNeutral: MaterialInstance,
    val ringAlert: MaterialInstance,
    val ringAttack: MaterialInstance,
    val tracerCyan: MaterialInstance,
    val impactOrange: MaterialInstance,
    val impactCrimson: MaterialInstance,
    val sparkWhite: MaterialInstance,
    val portalCyan: MaterialInstance,
    val hullDark: MaterialInstance,
)

/**
 * Loads and pools REAL textured, animated 3D GLB characters and animals directly from
 * `app/src/main/assets/models/`:
 *  - `zombie.glb`: CC BY 4.0 skinned humanoid zombie with 3 PBR textures & `'ANIMATION ZOMBIE'`
 *  - `lion.glb`: CC0 realistic 19k-tri African lion with 3 PBR textures
 *
 * Uses Filament `createInstancedModel(...)` so textures & geometry are uploaded ONCE to GPU
 * and shared across simultaneous enemies for smooth FPS and low Android memory usage.
 */
class Creature3DFactory(
    private val context: Context,
    private val engine: Engine,
    private val materialLoader: MaterialLoader,
    private val modelLoader: ModelLoader,
) {
    val materials: CreatureMaterials = CreatureMaterials(
        hpGreen = createEmissive(Color(0xFF00FF9C)),
        hpAmber = createEmissive(Color(0xFFFFC400)),
        hpRed = createEmissive(Color(0xFFFF1744)),
        hpBgDark = materialLoader.createColorInstance(
            color = Color(0xCC0A1118),
            metallic = 0.1f,
            roughness = 0.8f,
            reflectance = 0.1f,
        ),
        shadowDisc = materialLoader.createColorInstance(
            color = Color(0x78000000),
            metallic = 0.0f,
            roughness = 1.0f,
            reflectance = 0.0f,
        ),
        ringNeutral = createEmissive(Color(0x8800E5FF)),
        ringAlert = createEmissive(Color(0xCCFFC400)),
        ringAttack = createEmissive(Color(0xFFFF1744)),
        tracerCyan = createEmissive(Color(0xFF18FFFF)),
        impactOrange = createEmissive(Color(0xFFFF9100)),
        impactCrimson = createEmissive(Color(0xFFD50000)),
        sparkWhite = createEmissive(Color(0xFFFFFFFF)),
        portalCyan = createEmissive(Color(0xFF2BF2FF)),
        hullDark = materialLoader.createColorInstance(
            color = Color(0xFF16202B),
            metallic = 0.85f,
            roughness = 0.32f,
            reflectance = 0.55f,
        ),
    )

    private val zombieInstances: List<FilamentInstance> = runCatching {
        modelLoader.createInstancedModel(
            assetFileLocation = "models/zombie.glb",
            count = MAX_ZOMBIE_POOL,
        )
    }.onFailure { err ->
        Log.e(CREATURE_FACTORY_TAG, "Failed to load instanced zombie.glb", err)
    }.getOrDefault(emptyList())

    private val lionInstances: List<FilamentInstance> = runCatching {
        modelLoader.createInstancedModel(
            assetFileLocation = "models/lion.glb",
            count = MAX_LION_POOL,
        )
    }.onFailure { err ->
        Log.e(CREATURE_FACTORY_TAG, "Failed to load instanced lion.glb", err)
    }.getOrDefault(emptyList())

    private val zombieInUse = BooleanArray(zombieInstances.size)
    private val lionInUse = BooleanArray(lionInstances.size)

    val hasZombieGlb: Boolean get() = zombieInstances.isNotEmpty()
    val hasLionGlb: Boolean get() = lionInstances.isNotEmpty()
    val hasAllRealModels: Boolean get() = hasZombieGlb && hasLionGlb

    private fun createEmissive(color: Color): MaterialInstance {
        return materialLoader.createColorInstance(
            color = color,
            metallic = 0.05f,
            roughness = 0.25f,
            reflectance = 0.6f,
        ).also { instance ->
            runCatching {
                if (instance.material.hasParameter("emissiveFactor")) {
                    instance.setParameter("emissiveFactor", color.red, color.green, color.blue)
                }
            }
        }
    }

    fun acquireRig(type: DroneType): Creature3DRig? {
        val isLion = type == DroneType.LION
        val pool = if (isLion) lionInstances else zombieInstances
        val flags = if (isLion) lionInUse else zombieInUse

        val freeIdx = flags.indices.firstOrNull { !flags[it] } ?: return null
        flags[freeIdx] = true
        val filamentInstance = pool[freeIdx]

        val desiredHeight = when (type) {
            DroneType.LION -> 1.15f
            DroneType.ZOMBIE_BRUTE -> 2.15f
            DroneType.ZOMBIE_RUNNER -> 1.68f
            else -> 1.82f
        }
        val hitCenterY = if (isLion) 0.58f else desiredHeight * 0.56f
        val hitRadius = when (type) {
            DroneType.LION -> 0.78f
            DroneType.ZOMBIE_BRUTE -> 0.74f
            else -> 0.62f
        }

        val root = Node(engine = engine)
        val modelPivot = Node(engine = engine)

        val modelNode = runCatching {
            ModelNode(
                modelInstance = filamentInstance,
                autoAnimate = false,
                scaleToUnits = null,
                centerOrigin = null,
            ).apply {
                // Ground precisely using the real GLB bounding box:
                // SceneView's centerOrigin(Float3(0,-1,0)) ADDS origin*size, which buries models underground!
                val box = boundingBox
                val cx = box.center[0]
                val cy = box.center[1]
                val cz = box.center[2]
                val hx = box.halfExtent[0]
                val hy = box.halfExtent[1]
                val rawHeight = (hy * 2f).coerceAtLeast(0.01f)
                val minY = cy - hy
                val uniformScale = desiredHeight / rawHeight
                scale = Scale(uniformScale)
                position = Position(
                    x = -cx * uniformScale,
                    y = -minY * uniformScale,
                    z = -cz * uniformScale,
                )
                isShadowCaster = true
                isShadowReceiver = true
                Log.i(
                    CREATURE_FACTORY_TAG,
                    "Acquired $type GLB: rawH=$rawHeight minY=$minY scale=$uniformScale halfX=$hx",
                )
            }
        }.onFailure { err ->
            Log.e(CREATURE_FACTORY_TAG, "ModelNode setup failed for $type", err)
            flags[freeIdx] = false
        }.getOrNull() ?: return null

        val animator = runCatching { modelNode.animator }.getOrNull()
        if (animator != null && animator.animationCount > 0) {
            runCatching {
                animator.applyAnimation(0, 0f)
                animator.updateBoneMatrices()
            }
        }

        modelPivot.addChildNode(modelNode)
        root.addChildNode(modelPivot)

        // Ground contact shadow disc (soft grounding directly under feet/paws)
        val shadowRadius = if (isLion) 0.78f else if (type == DroneType.ZOMBIE_BRUTE) 0.66f else 0.50f
        root.addChildNode(
            CylinderNode(
                engine = engine,
                radius = shadowRadius,
                height = 0.012f,
                materialInstance = materials.shadowDisc,
            ).apply {
                position = Position(0f, 0.008f, 0f)
            }
        )

        // Diegetic tactical threat ring on the floor (changes color with AI state!)
        val statusRing = CylinderNode(
            engine = engine,
            radius = shadowRadius + 0.16f,
            height = 0.016f,
            materialInstance = materials.ringNeutral,
        ).apply {
            position = Position(0f, 0.004f, 0f)
        }
        root.addChildNode(statusRing)

        // Floating 3D world-space health bar right above the creature's head
        val hpBarY = desiredHeight + if (isLion) 0.28f else 0.24f
        val barWidth = if (isLion || type == DroneType.ZOMBIE_BRUTE) 0.86f else 0.68f
        root.addChildNode(
            CubeNode(
                engine = engine,
                size = Size(barWidth + 0.04f, 0.09f, 0.028f),
                materialInstance = materials.hpBgDark,
            ).apply {
                position = Position(0f, hpBarY, 0f)
            }
        )
        val hpFillCube = CubeNode(
            engine = engine,
            size = Size(barWidth, 0.064f, 0.036f),
            materialInstance = materials.hpGreen,
        )
        val hpFillNode = Node(engine = engine).apply {
            position = Position(0f, hpBarY, 0f)
            addChildNode(hpFillCube)
        }
        root.addChildNode(hpFillNode)

        return Creature3DRig(
            rootNode = root,
            modelPivot = modelPivot,
            modelNode = modelNode,
            animator = animator,
            hpFillNode = hpFillNode,
            hpFillMaterialNode = hpFillCube,
            statusRingNode = statusRing,
            baseHeightMeters = desiredHeight,
            hitCenterHeightMeters = hitCenterY,
            hitRadiusMeters = hitRadius,
            isLion = isLion,
            modelPoolIndex = freeIdx,
        )
    }

    fun releaseRig(rig: Creature3DRig) {
        val flags = if (rig.isLion) lionInUse else zombieInUse
        if (rig.modelPoolIndex in flags.indices) {
            flags[rig.modelPoolIndex] = false
        }
    }

    /**
     * Drives skeletal glTF animation (Zombie) or dynamic physical locomotion (Lion),
     * AI state threat ring color, floating 3D HP bar, hit recoil, and death collapse.
     */
    fun applyRigAnimation(rig: Creature3DRig, agent: EnemyAiAgent, elapsedSec: Float) {
        // 1. Update skeletal glTF animation on Zombie when available
        val anim = rig.animator
        if (anim != null && anim.animationCount > 0 && agent.state != EnemyAiState.DEAD) {
            runCatching {
                val duration = anim.getAnimationDuration(0).coerceAtLeast(0.1f)
                val t = agent.animTimeSec % duration
                anim.applyAnimation(0, t)
                anim.updateBoneMatrices()
            }
        }

        // 2. Smooth body motion, breathing, gallop/pounce, damage recoil, and death collapse
        var posY = 0f
        var posZ = agent.lungeOffset
        var pitchDeg = 0f
        var rollDeg = 0f
        var scaleY = 1f

        when (agent.state) {
            EnemyAiState.IDLE -> {
                scaleY = 1f + sin(elapsedSec * 2.2f + agent.stridePhase) * 0.025f
            }
            EnemyAiState.PATROL -> {
                posY = abs(sin(agent.stridePhase)) * (if (rig.isLion) 0.06f else 0.03f)
                rollDeg = sin(agent.stridePhase * 0.5f) * (if (rig.isLion) 2.5f else 3.2f)
            }
            EnemyAiState.DETECT -> {
                posY = 0.05f
                pitchDeg = if (rig.isLion) -6f else -4f
                scaleY = 1.04f
            }
            EnemyAiState.CHASE -> {
                if (rig.isLion) {
                    // Energetic bounding big-cat gallop!
                    posY = abs(sin(agent.stridePhase)) * 0.22f
                    pitchDeg = sin(agent.stridePhase) * 11f
                    rollDeg = sin(agent.stridePhase * 0.5f) * 3.5f
                } else {
                    posY = abs(sin(agent.stridePhase)) * 0.05f
                    pitchDeg = 7f
                    rollDeg = sin(agent.stridePhase * 0.5f) * 5.0f
                }
            }
            EnemyAiState.ATTACK -> {
                posY = if (rig.isLion) sin(agent.lungeOffset * Math.PI.toFloat()) * 0.35f else 0.04f
                pitchDeg = if (rig.isLion) 16f else 12f
            }
            EnemyAiState.DAMAGE -> {
                pitchDeg = -18f
                rollDeg = sin(elapsedSec * 40f) * 8f
                posZ = -0.14f
            }
            EnemyAiState.DEAD -> {
                val p = agent.deathProgress
                rollDeg = if (rig.isLion) 82f * p else 0f
                pitchDeg = if (rig.isLion) 0f else -86f * p
                posY = -0.08f * p
            }
        }

        rig.modelPivot.position = Position(0f, posY, posZ)
        rig.modelPivot.rotation = Rotation(x = pitchDeg, y = 0f, z = rollDeg)
        rig.modelPivot.scale = Scale(x = 1f, y = scaleY, z = 1f)

        // 3. Health bar scale & color
        val frac = agent.hpFraction.coerceAtLeast(0.01f)
        rig.hpFillNode.scale = Scale(x = if (agent.state == EnemyAiState.DEAD) 0.001f else frac, y = 1f, z = 1f)
        rig.hpFillMaterialNode.materialInstance = when {
            agent.hitFlashTimer > 0f -> materials.sparkWhite
            frac > 0.55f -> materials.hpGreen
            frac > 0.28f -> materials.hpAmber
            else -> materials.hpRed
        }

        // 4. Ground threat ring telegraph color
        rig.statusRingNode.materialInstance = when {
            agent.hitFlashTimer > 0f -> materials.sparkWhite
            agent.state == EnemyAiState.ATTACK -> materials.ringAttack
            agent.state == EnemyAiState.CHASE || agent.state == EnemyAiState.DETECT -> materials.ringAlert
            else -> materials.ringNeutral
        }
    }

    fun createTracerBoltNode(): Node {
        return CylinderNode(
            engine = engine,
            radius = 0.018f,
            height = 0.72f,
            materialInstance = materials.tracerCyan,
        ).apply {
            rotation = Rotation(x = 90f, y = 0f, z = 0f)
        }
    }

    fun createImpactParticleNode(isCrimson: Boolean, isBright: Boolean): Node {
        val mat = when {
            isBright -> materials.sparkWhite
            isCrimson -> materials.impactCrimson
            else -> materials.impactOrange
        }
        return SphereNode(
            engine = engine,
            radius = if (isBright) 0.040f else 0.058f,
            materialInstance = mat,
        )
    }

    fun createPortalRingNode(): Node {
        return Node(engine = engine).apply {
            addChildNode(
                CylinderNode(engine = engine, radius = 0.55f, height = 0.025f, materialInstance = materials.portalCyan)
            )
            addChildNode(
                CylinderNode(engine = engine, radius = 0.34f, height = 0.038f, materialInstance = materials.hullDark)
            )
        }
    }
}
