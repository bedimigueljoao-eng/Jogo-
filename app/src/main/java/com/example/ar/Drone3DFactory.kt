package com.example.ar

import android.content.Context
import androidx.compose.ui.graphics.Color
import com.google.android.filament.Engine
import com.google.android.filament.MaterialInstance
import dev.romainguy.kotlin.math.Float3
import io.github.sceneview.loaders.MaterialLoader
import io.github.sceneview.loaders.ModelLoader
import io.github.sceneview.math.Position
import io.github.sceneview.math.Rotation
import io.github.sceneview.math.Size
import io.github.sceneview.node.CubeNode
import io.github.sceneview.node.CylinderNode
import io.github.sceneview.node.ModelNode
import io.github.sceneview.node.Node
import io.github.sceneview.node.SphereNode
import com.example.game.DroneType

class Drone3DRig(
    val rootNode: Node,
    val rotorNodes: List<Node>,
    val eyeSphereNode: SphereNode?,
    val baseEyeMaterial: MaterialInstance,
    val usedGlbModel: Boolean,
)

class Drone3DMaterials(
    val hullDark: MaterialInstance,
    val hullSteel: MaterialInstance,
    val rotorBlade: MaterialInstance,
    val scoutGlow: MaterialInstance,
    val assaultGlow: MaterialInstance,
    val heavyGlow: MaterialInstance,
    val banditGlow: MaterialInstance,
    val warriorGlow: MaterialInstance,
    val alertRed: MaterialInstance,
    val laserCyan: MaterialInstance,
    val laserRed: MaterialInstance,
    val sparkWhite: MaterialInstance,
    val explosionOrange: MaterialInstance,
    val portalCyan: MaterialInstance,
) {
    fun accentFor(type: DroneType): MaterialInstance = when (type) {
        DroneType.SCOUT -> scoutGlow
        DroneType.ASSAULT -> assaultGlow
        DroneType.HEAVY -> heavyGlow
        DroneType.BANDIT -> banditGlow
        DroneType.WARRIOR -> warriorGlow
    }
}

/**
 * Builds metallic Filament PBR 3D drones, bandits, warriors, portals, laser bolts, and explosion
 * debris — and automatically loads `assets/models/drone.glb` when bundled in the project.
 */
class Drone3DFactory(
    private val context: Context,
    private val engine: Engine,
    private val materialLoader: MaterialLoader,
    private val modelLoader: ModelLoader,
) {
    val materials: Drone3DMaterials = Drone3DMaterials(
        hullDark = materialLoader.createColorInstance(
            color = Color(0xFF141B24),
            metallic = 0.94f,
            roughness = 0.24f,
            reflectance = 0.72f,
        ),
        hullSteel = materialLoader.createColorInstance(
            color = Color(0xFF313E4F),
            metallic = 0.88f,
            roughness = 0.34f,
            reflectance = 0.62f,
        ),
        rotorBlade = materialLoader.createColorInstance(
            color = Color(0xFF1F2730),
            metallic = 0.55f,
            roughness = 0.38f,
            reflectance = 0.45f,
        ),
        scoutGlow = createBrightMaterial(Color(0xFF00F0FF)),
        assaultGlow = createBrightMaterial(Color(0xFFFF5E3A)),
        heavyGlow = createBrightMaterial(Color(0xFFFFC400)),
        banditGlow = createBrightMaterial(Color(0xFFFF2E93)),
        warriorGlow = createBrightMaterial(Color(0xFF00FF9C)),
        alertRed = createBrightMaterial(Color(0xFFFF1744)),
        laserCyan = createBrightMaterial(Color(0xFF18FFFF)),
        laserRed = createBrightMaterial(Color(0xFFFF1744)),
        sparkWhite = createBrightMaterial(Color(0xFFFFFFFF)),
        explosionOrange = createBrightMaterial(Color(0xFFFF9100)),
        portalCyan = createBrightMaterial(Color(0xFF2BF2FF)),
    )

    val hasGlbModel: Boolean = runCatching {
        context.assets.list("models")?.contains("drone.glb") == true
    }.getOrDefault(false)

    private fun createBrightMaterial(color: Color): MaterialInstance {
        return materialLoader.createColorInstance(
            color = color,
            metallic = 0.08f,
            roughness = 0.14f,
            reflectance = 0.9f,
        ).also { instance ->
            // Guard parameter existence to avoid Filament native panic/abort when shader lacks it
            runCatching {
                if (instance.material.hasParameter("emissiveFactor")) {
                    instance.setParameter("emissiveFactor", color.red, color.green, color.blue)
                }
            }
        }
    }

    fun createUnitRig(type: DroneType): Drone3DRig {
        val root = Node(engine = engine)

        // Try loading user-supplied `app/src/main/assets/models/drone.glb` for drone types first
        if (hasGlbModel && !type.isGroundUnit) {
            val loadedModel = runCatching {
                val instance = modelLoader.createModelInstance("models/drone.glb")
                val targetScale = when (type) {
                    DroneType.SCOUT -> 0.55f
                    DroneType.ASSAULT -> 0.72f
                    DroneType.HEAVY -> 0.95f
                    else -> 0.65f
                }
                ModelNode(
                    modelInstance = instance,
                    scaleToUnits = targetScale,
                )
            }.getOrNull()

            if (loadedModel != null) {
                root.addChildNode(loadedModel)
                // Add glowing front optic beacon so charging / hit-state reads clearly on any GLB
                val eyeMat = materials.accentFor(type)
                val eyeNode = SphereNode(
                    engine = engine,
                    radius = 0.055f,
                    materialInstance = eyeMat,
                ).apply {
                    position = Position(0f, 0f, 0.22f)
                }
                root.addChildNode(eyeNode)
                return Drone3DRig(
                    rootNode = root,
                    rotorNodes = emptyList(),
                    eyeSphereNode = eyeNode,
                    baseEyeMaterial = eyeMat,
                    usedGlbModel = true,
                )
            }
        }

        // Rich multi-node Filament PBR procedural 3D models
        return when (type) {
            DroneType.SCOUT -> buildQuadDroneRig(
                root = root,
                accent = materials.scoutGlow,
                bodyRadius = 0.14f,
                armSpan = 0.26f,
                rotorRadius = 0.10f,
                heavyArmor = false,
            )
            DroneType.ASSAULT -> buildQuadDroneRig(
                root = root,
                accent = materials.assaultGlow,
                bodyRadius = 0.19f,
                armSpan = 0.34f,
                rotorRadius = 0.12f,
                heavyArmor = false,
                addCannons = true,
            )
            DroneType.HEAVY -> buildQuadDroneRig(
                root = root,
                accent = materials.heavyGlow,
                bodyRadius = 0.26f,
                armSpan = 0.44f,
                rotorRadius = 0.15f,
                heavyArmor = true,
                addCannons = true,
            )
            DroneType.BANDIT -> buildBandit3DRig(root)
            DroneType.WARRIOR -> buildWarrior3DRig(root)
        }
    }

    private fun buildQuadDroneRig(
        root: Node,
        accent: MaterialInstance,
        bodyRadius: Float,
        armSpan: Float,
        rotorRadius: Float,
        heavyArmor: Boolean,
        addCannons: Boolean = false,
    ): Drone3DRig {
        // Metallic central chassis shell
        val body = SphereNode(
            engine = engine,
            radius = bodyRadius,
            materialInstance = materials.hullDark,
        ).apply {
            scale = Float3(1.15f, 0.56f, 1.30f)
        }
        root.addChildNode(body)

        // Top armored carapace plate
        val topPlate = CubeNode(
            engine = engine,
            size = Size(bodyRadius * 1.4f, bodyRadius * 0.22f, bodyRadius * 1.6f),
            materialInstance = materials.hullSteel,
        ).apply {
            position = Position(0f, bodyRadius * 0.42f, 0f)
        }
        root.addChildNode(topPlate)

        if (heavyArmor) {
            // Side armored skirts
            for (side in listOf(-1f, 1f)) {
                root.addChildNode(
                    CubeNode(
                        engine = engine,
                        size = Size(bodyRadius * 0.36f, bodyRadius * 0.42f, bodyRadius * 1.7f),
                        materialInstance = materials.hullSteel,
                    ).apply {
                        position = Position(side * bodyRadius * 1.15f, 0f, 0f)
                    }
                )
            }
        }

        // Front glowing optic camera lens facing player (+Z local forward)
        val eyeHousing = CylinderNode(
            engine = engine,
            radius = bodyRadius * 0.46f,
            height = bodyRadius * 0.36f,
            materialInstance = materials.hullSteel,
        ).apply {
            position = Position(0f, -bodyRadius * 0.04f, bodyRadius * 1.12f)
            rotation = Rotation(x = 90f, y = 0f, z = 0f)
        }
        root.addChildNode(eyeHousing)

        val eyeSphere = SphereNode(
            engine = engine,
            radius = bodyRadius * 0.32f,
            materialInstance = accent,
        ).apply {
            position = Position(0f, -bodyRadius * 0.04f, bodyRadius * 1.28f)
        }
        root.addChildNode(eyeSphere)

        // Optional dual under-slung weapon barrels
        if (addCannons) {
            for (side in listOf(-1f, 1f)) {
                val barrel = CylinderNode(
                    engine = engine,
                    radius = bodyRadius * 0.11f,
                    height = bodyRadius * 1.25f,
                    materialInstance = materials.hullSteel,
                ).apply {
                    position = Position(side * bodyRadius * 0.68f, -bodyRadius * 0.46f, bodyRadius * 0.55f)
                    rotation = Rotation(x = 90f, y = 0f, z = 0f)
                }
                root.addChildNode(barrel)

                val tip = SphereNode(
                    engine = engine,
                    radius = bodyRadius * 0.09f,
                    materialInstance = accent,
                ).apply {
                    position = Position(side * bodyRadius * 0.68f, -bodyRadius * 0.46f, bodyRadius * 1.18f)
                }
                root.addChildNode(tip)
            }
        }

        // 4 diagonal metallic arms + spinning 3D rotor hubs
        val rotorOffsets = listOf(
            Position(-armSpan, bodyRadius * 0.22f, -armSpan * 0.85f),
            Position(armSpan, bodyRadius * 0.22f, -armSpan * 0.85f),
            Position(-armSpan, bodyRadius * 0.22f, armSpan * 0.85f),
            Position(armSpan, bodyRadius * 0.22f, armSpan * 0.85f),
        )
        val rotorNodes = mutableListOf<Node>()

        for (offset in rotorOffsets) {
            val yawAngle = Math.toDegrees(kotlin.math.atan2(offset.x.toDouble(), offset.z.toDouble())).toFloat()
            val armLen = kotlin.math.hypot(offset.x, offset.z)

            // Structural boom arm
            root.addChildNode(
                CubeNode(
                    engine = engine,
                    size = Size(0.036f, 0.032f, armLen),
                    materialInstance = materials.hullSteel,
                ).apply {
                    position = Position(offset.x * 0.5f, bodyRadius * 0.12f, offset.z * 0.5f)
                    rotation = Rotation(x = 0f, y = yawAngle, z = 0f)
                }
            )

            // Motor nacelle cylinder
            root.addChildNode(
                CylinderNode(
                    engine = engine,
                    radius = rotorRadius * 0.34f,
                    height = 0.08f,
                    materialInstance = materials.hullDark,
                ).apply {
                    position = offset
                }
            )

            // Glowing accent ring collar
            root.addChildNode(
                CylinderNode(
                    engine = engine,
                    radius = rotorRadius * 0.42f,
                    height = 0.02f,
                    materialInstance = accent,
                ).apply {
                    position = Position(offset.x, offset.y + 0.03f, offset.z)
                }
            )

            // Spinning rotor hub with cross blades
            val rotorHub = Node(engine = engine).apply {
                position = Position(offset.x, offset.y + 0.055f, offset.z)
                addChildNode(
                    CubeNode(
                        engine = engine,
                        size = Size(rotorRadius * 2.15f, 0.012f, 0.028f),
                        materialInstance = materials.rotorBlade,
                    )
                )
                addChildNode(
                    CubeNode(
                        engine = engine,
                        size = Size(0.028f, 0.012f, rotorRadius * 2.15f),
                        materialInstance = materials.rotorBlade,
                    )
                )
                addChildNode(
                    SphereNode(
                        engine = engine,
                        radius = 0.022f,
                        materialInstance = accent,
                    )
                )
            }
            root.addChildNode(rotorHub)
            rotorNodes.add(rotorHub)
        }

        return Drone3DRig(
            rootNode = root,
            rotorNodes = rotorNodes,
            eyeSphereNode = eyeSphere,
            baseEyeMaterial = accent,
            usedGlbModel = false,
        )
    }

    private fun buildBandit3DRig(root: Node): Drone3DRig {
        val accent = materials.banditGlow
        // Armored torso
        root.addChildNode(
            CubeNode(engine = engine, size = Size(0.32f, 0.44f, 0.22f), materialInstance = materials.hullDark)
        )
        // Shoulders
        for (side in listOf(-1f, 1f)) {
            root.addChildNode(
                SphereNode(engine = engine, radius = 0.10f, materialInstance = materials.hullSteel).apply {
                    position = Position(side * 0.21f, 0.15f, 0f)
                }
            )
        }
        // Helmet head
        root.addChildNode(
            SphereNode(engine = engine, radius = 0.135f, materialInstance = materials.hullSteel).apply {
                position = Position(0f, 0.34f, 0f)
            }
        )
        // Glowing visor eye
        val visor = SphereNode(engine = engine, radius = 0.075f, materialInstance = accent).apply {
            position = Position(0f, 0.34f, 0.11f)
            scale = Float3(1.55f, 0.45f, 0.65f)
        }
        root.addChildNode(visor)
        // Energy rifle aiming forward (+Z)
        root.addChildNode(
            CylinderNode(engine = engine, radius = 0.03f, height = 0.52f, materialInstance = materials.hullSteel).apply {
                position = Position(0.18f, 0.04f, 0.24f)
                rotation = Rotation(x = 90f, y = 0f, z = 0f)
            }
        )
        // Hover thruster ring beneath boots
        val thruster = Node(engine = engine).apply {
            position = Position(0f, -0.32f, 0f)
            addChildNode(
                CylinderNode(engine = engine, radius = 0.18f, height = 0.03f, materialInstance = accent)
            )
            addChildNode(
                CubeNode(engine = engine, size = Size(0.42f, 0.016f, 0.035f), materialInstance = materials.rotorBlade)
            )
        }
        root.addChildNode(thruster)

        return Drone3DRig(
            rootNode = root,
            rotorNodes = listOf(thruster),
            eyeSphereNode = visor,
            baseEyeMaterial = accent,
            usedGlbModel = false,
        )
    }

    private fun buildWarrior3DRig(root: Node): Drone3DRig {
        val accent = materials.warriorGlow
        // Heavy armored chest
        root.addChildNode(
            CubeNode(engine = engine, size = Size(0.44f, 0.52f, 0.28f), materialInstance = materials.hullDark)
        )
        // Broad armored pauldrons
        for (side in listOf(-1f, 1f)) {
            root.addChildNode(
                CubeNode(engine = engine, size = Size(0.18f, 0.18f, 0.24f), materialInstance = materials.hullSteel).apply {
                    position = Position(side * 0.28f, 0.18f, 0f)
                }
            )
        }
        // Armored helm + glowing visor
        root.addChildNode(
            CubeNode(engine = engine, size = Size(0.24f, 0.24f, 0.24f), materialInstance = materials.hullSteel).apply {
                position = Position(0f, 0.39f, 0f)
            }
        )
        val coreEye = SphereNode(engine = engine, radius = 0.095f, materialInstance = accent).apply {
            position = Position(0f, 0.05f, 0.16f)
        }
        root.addChildNode(coreEye)

        // Left arm emerald holographic energy shield
        root.addChildNode(
            CubeNode(engine = engine, size = Size(0.05f, 0.56f, 0.36f), materialInstance = accent).apply {
                position = Position(-0.38f, 0.02f, 0.18f)
                rotation = Rotation(x = 0f, y = 25f, z = 0f)
            }
        )
        // Right arm glowing plasma blade
        val blade = CubeNode(engine = engine, size = Size(0.04f, 0.68f, 0.06f), materialInstance = accent).apply {
            position = Position(0.38f, 0.18f, 0.20f)
            rotation = Rotation(x = 22f, y = 0f, z = -12f)
        }
        root.addChildNode(blade)

        return Drone3DRig(
            rootNode = root,
            rotorNodes = listOf(blade),
            eyeSphereNode = coreEye,
            baseEyeMaterial = accent,
            usedGlbModel = false,
        )
    }

    fun createPortalRingNode(): Node {
        return Node(engine = engine).apply {
            addChildNode(
                CylinderNode(engine = engine, radius = 0.42f, height = 0.025f, materialInstance = materials.portalCyan)
            )
            addChildNode(
                CylinderNode(engine = engine, radius = 0.24f, height = 0.04f, materialInstance = materials.hullDark)
            )
        }
    }

    fun createLaserBoltNode(isEnemy: Boolean): Node {
        val mat = if (isEnemy) materials.laserRed else materials.laserCyan
        return CylinderNode(
            engine = engine,
            radius = if (isEnemy) 0.026f else 0.020f,
            height = if (isEnemy) 0.55f else 0.68f,
            materialInstance = mat,
        ).apply {
            rotation = Rotation(x = 90f, y = 0f, z = 0f)
        }
    }

    fun createFragmentNode(isBright: Boolean, accent: MaterialInstance): Node {
        return if (isBright) {
            SphereNode(
                engine = engine,
                radius = 0.045f + (Math.random().toFloat() * 0.035f),
                materialInstance = if (Math.random() > 0.45) materials.explosionOrange else accent,
            )
        } else {
            CubeNode(
                engine = engine,
                size = Size(
                    0.06f + Math.random().toFloat() * 0.08f,
                    0.04f + Math.random().toFloat() * 0.06f,
                    0.06f + Math.random().toFloat() * 0.08f,
                ),
                materialInstance = if (Math.random() > 0.5) materials.hullDark else materials.hullSteel,
            )
        }
    }
}
