<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import * as THREE from 'three'
import { OrbitControls } from 'three/addons/controls/OrbitControls.js'
import type { GraphEdge, GraphNode } from '../api/client'
import { useTheme } from '../composables/useTheme'
import { resolveThreeGraphPalette } from '../domain/threeGraphTheme'

const props = defineProps<{ nodes: GraphNode[]; edges: GraphEdge[]; selectedId?: string }>()
const emit = defineEmits<{ select: [id: string] }>()
const { isDark } = useTheme()
const host = ref<HTMLElement | null>(null)
let renderer: THREE.WebGLRenderer | null = null
let scene: THREE.Scene | null = null
let camera: THREE.PerspectiveCamera | null = null
let controls: OrbitControls | null = null
let graphGroup: THREE.Group | null = null
let ambientLight: THREE.AmbientLight | null = null
let directionalLight: THREE.DirectionalLight | null = null
let nodeMeshes: THREE.Mesh[] = []
const nodeMeshMap = new Map<string, THREE.Mesh>()
const nodePositions = new Map<string, THREE.Vector3>()
const nodeTargetScale = new Map<string, number>()
const edgeEntries: Array<{ line: THREE.Line; edge: GraphEdge }> = []
let focusTargetPos: THREE.Vector3 | null = null
let focusCameraPos: THREE.Vector3 | null = null
let resizeObserver: ResizeObserver | null = null
let frame = 0

function prefersReducedMotion(): boolean {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return false
  try {
    return window.matchMedia('(prefers-reduced-motion: reduce)').matches
  } catch {
    return false
  }
}

function disposeGraphGroup() {
  if (!graphGroup) return
  for (const child of [...graphGroup.children]) {
    if (child instanceof THREE.Mesh || child instanceof THREE.Line) {
      child.geometry.dispose()
      const materials = Array.isArray(child.material) ? child.material : [child.material]
      for (const material of materials) material.dispose()
    } else if (child instanceof THREE.Sprite) {
      child.material.map?.dispose()
      child.material.dispose()
    }
  }
  graphGroup.clear()
  nodeMeshes = []
  nodeMeshMap.clear()
  nodePositions.clear()
  nodeTargetScale.clear()
  edgeEntries.length = 0
}

function updateSelectionVisuals(focusCamera = true) {
  const palette = resolveThreeGraphPalette(isDark.value)
  const reduced = prefersReducedMotion()

  for (const [id, mesh] of nodeMeshMap.entries()) {
    const selected = id === props.selectedId
    const mat = mesh.material
    if (mat instanceof THREE.MeshStandardMaterial) {
      mat.color.set(selected ? palette.nodeSelected : palette.nodeDefault)
      mat.emissive.set(selected ? palette.nodeSelected : palette.background)
      mat.emissiveIntensity = selected ? 0.25 : 0
    }
    const targetScale = selected ? 1.28 : 1
    nodeTargetScale.set(id, targetScale)
    if (reduced) {
      mesh.scale.setScalar(targetScale)
    }
  }

  for (const entry of edgeEntries) {
    const adjacent = selectedEdge(entry.edge)
    const mat = entry.line.material
    if (mat instanceof THREE.LineBasicMaterial) {
      mat.color.set(adjacent ? palette.edgeSelected : palette.edgeDefault)
      mat.opacity = adjacent ? 0.95 : 0.38
    }
  }

  if (focusCamera && props.selectedId && controls && camera) {
    const pos = nodePositions.get(props.selectedId)
    if (pos) {
      const offset = camera.position.clone().sub(controls.target)
      const currentDist = Math.max(150, Math.min(480, offset.length() || 300))
      const dir = offset.lengthSq() > 0.001 ? offset.normalize() : new THREE.Vector3(0, 0, 1)
      const idealCam = pos.clone().add(dir.multiplyScalar(Math.min(currentDist, 280)))
      if (reduced) {
        controls.target.copy(pos)
        camera.position.copy(idealCam)
        controls.update()
        focusTargetPos = null
        focusCameraPos = null
      } else {
        focusTargetPos = pos.clone()
        focusCameraPos = idealCam
      }
    }
  }
}

function applySceneTheme() {
  if (!scene) return
  const palette = resolveThreeGraphPalette(isDark.value)
  scene.background = new THREE.Color(palette.background)
  if (ambientLight) {
    ambientLight.color.set(palette.ambientLight)
    ambientLight.intensity = palette.ambientIntensity
  }
  if (directionalLight) {
    directionalLight.color.set(palette.directionalLight)
    directionalLight.intensity = palette.directionalIntensity
  }
}

function labelSprite(text: string, fillStyle: string) {
  const canvas = document.createElement('canvas')
  canvas.width = 512; canvas.height = 96
  const context = canvas.getContext('2d')
  if (!context) return null
  context.clearRect(0, 0, canvas.width, canvas.height)
  context.font = 'bold 30px sans-serif'; context.fillStyle = fillStyle; context.textAlign = 'center'; context.textBaseline = 'middle'
  context.fillText(text.slice(0, 22), canvas.width / 2, canvas.height / 2)
  const sprite = new THREE.Sprite(new THREE.SpriteMaterial({ map: new THREE.CanvasTexture(canvas), transparent: true, depthTest: false }))
  sprite.scale.set(86, 16, 1)
  return sprite
}

function rebuild() {
  if (!graphGroup) return
  const group = graphGroup
  disposeGraphGroup()
  focusTargetPos = null
  focusCameraPos = null
  const palette = resolveThreeGraphPalette(isDark.value)
  const radius = Math.max(105, props.nodes.length * 15)
  props.nodes.forEach((node, index) => {
    const phi = Math.acos(1 - (2 * (index + 0.5)) / Math.max(1, props.nodes.length))
    const theta = Math.PI * (1 + Math.sqrt(5)) * index
    const position = new THREE.Vector3(radius * Math.cos(theta) * Math.sin(phi), radius * Math.cos(phi), radius * Math.sin(theta) * Math.sin(phi))
    nodePositions.set(node.id, position)
    const selected = node.id === props.selectedId
    const mesh = new THREE.Mesh(
      new THREE.SphereGeometry(10, 20, 14),
      new THREE.MeshStandardMaterial({
        color: selected ? palette.nodeSelected : palette.nodeDefault,
        emissive: selected ? palette.nodeSelected : palette.background,
        emissiveIntensity: selected ? 0.25 : 0,
        roughness: 0.72,
      }),
    )
    mesh.position.copy(position)
    mesh.scale.setScalar(selected ? 1.28 : 1)
    mesh.userData.id = node.id
    nodeMeshes.push(mesh)
    nodeMeshMap.set(node.id, mesh)
    nodeTargetScale.set(node.id, selected ? 1.28 : 1)
    group.add(mesh)
    const label = labelSprite(node.label, palette.labelFill)
    if (label) { label.position.copy(position).add(new THREE.Vector3(0, -18, 0)); group.add(label) }
  })
  for (const edge of props.edges) {
    const source = nodePositions.get(edge.source); const target = nodePositions.get(edge.target)
    if (!source || !target) continue
    const geometry = new THREE.BufferGeometry().setFromPoints([source, target])
    const line = new THREE.Line(
      geometry,
      new THREE.LineBasicMaterial({
        color: selectedEdge(edge) ? palette.edgeSelected : palette.edgeDefault,
        transparent: true,
        opacity: selectedEdge(edge) ? 0.95 : 0.38,
      }),
    )
    edgeEntries.push({ line, edge })
    group.add(line)
  }
}

function selectedEdge(edge: GraphEdge) { return props.selectedId === edge.source || props.selectedId === edge.target }
function resize() {
  if (!host.value || !renderer || !camera) return
  const width = Math.max(1, host.value.clientWidth); const height = Math.max(1, host.value.clientHeight)
  camera.aspect = width / height; camera.updateProjectionMatrix(); renderer.setSize(width, height, false)
}
function onPointerDown(event: PointerEvent) {
  if (!host.value || !camera || !renderer) return
  const rect = renderer.domElement.getBoundingClientRect()
  const pointer = new THREE.Vector2(((event.clientX - rect.left) / rect.width) * 2 - 1, -((event.clientY - rect.top) / rect.height) * 2 + 1)
  const raycaster = new THREE.Raycaster(); raycaster.setFromCamera(pointer, camera)
  const hit = raycaster.intersectObjects(nodeMeshes)[0]?.object.userData.id
  if (typeof hit === 'string') emit('select', hit)
}
function onControlStart() {
  focusTargetPos = null
  focusCameraPos = null
}
function animate() {
  frame = requestAnimationFrame(animate)
  for (const [id, mesh] of nodeMeshMap.entries()) {
    const targetScale = nodeTargetScale.get(id) ?? 1
    if (Math.abs(mesh.scale.x - targetScale) > 0.002) {
      const nextScale = mesh.scale.x + (targetScale - mesh.scale.x) * 0.14
      mesh.scale.setScalar(nextScale)
    } else if (mesh.scale.x !== targetScale) {
      mesh.scale.setScalar(targetScale)
    }
  }
  if (focusTargetPos && focusCameraPos && controls && camera) {
    controls.target.lerp(focusTargetPos, 0.12)
    camera.position.lerp(focusCameraPos, 0.12)
    if (controls.target.distanceToSquared(focusTargetPos) < 0.25 && camera.position.distanceToSquared(focusCameraPos) < 0.25) {
      controls.target.copy(focusTargetPos)
      camera.position.copy(focusCameraPos)
      focusTargetPos = null
      focusCameraPos = null
    }
  }
  controls?.update()
  if (renderer && scene && camera) renderer.render(scene, camera)
}

onMounted(() => {
  if (!host.value) return
  const palette = resolveThreeGraphPalette(isDark.value)
  scene = new THREE.Scene(); scene.background = new THREE.Color(palette.background)
  camera = new THREE.PerspectiveCamera(45, 1, 1, 1600); camera.position.set(0, 0, 360)
  renderer = new THREE.WebGLRenderer({ antialias: true, alpha: true, preserveDrawingBuffer: true }); renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2)); host.value.appendChild(renderer.domElement)
  controls = new OrbitControls(camera, renderer.domElement); controls.enableDamping = true; controls.dampingFactor = .08; controls.minDistance = 140; controls.maxDistance = 700
  controls.addEventListener('start', onControlStart)
  ambientLight = new THREE.AmbientLight(palette.ambientLight, palette.ambientIntensity)
  scene.add(ambientLight)
  directionalLight = new THREE.DirectionalLight(palette.directionalLight, palette.directionalIntensity)
  directionalLight.position.set(180, 220, 220)
  scene.add(directionalLight)
  graphGroup = new THREE.Group(); scene.add(graphGroup); rebuild(); resize(); resizeObserver = new ResizeObserver(resize); resizeObserver.observe(host.value); renderer.domElement.addEventListener('pointerdown', onPointerDown); animate()
})
watch(() => [props.nodes, props.edges], rebuild, { deep: true })
watch(() => props.selectedId, () => { updateSelectionVisuals(true) })
watch(isDark, () => { applySceneTheme(); updateSelectionVisuals(false) })
onBeforeUnmount(() => { cancelAnimationFrame(frame); resizeObserver?.disconnect(); renderer?.domElement.removeEventListener('pointerdown', onPointerDown); controls?.removeEventListener('start', onControlStart); disposeGraphGroup(); controls?.dispose(); renderer?.dispose(); renderer?.domElement.remove(); renderer = null; scene = null; camera = null; controls = null; graphGroup = null; ambientLight = null; directionalLight = null; focusTargetPos = null; focusCameraPos = null })
</script>

<template><div ref="host" class="three-graph-canvas" data-testid="three-graph-canvas" aria-label="Three.js 三维知识图谱"><span class="three-graph-hint">拖拽旋转 · 滚轮缩放 · 点击节点查看证据</span></div></template>

<style scoped>
.three-graph-canvas{position:relative;width:100%;height:100%;min-width:0;min-height:390px;overflow:hidden;cursor:grab}
.three-graph-canvas:active{cursor:grabbing}
.three-graph-canvas :deep(canvas){position:absolute;inset:0;display:block;width:100%;height:100%}
.three-graph-hint{position:absolute;right:16px;bottom:16px;z-index:2;max-width:calc(100% - 32px);padding:6px 12px;color:var(--text-muted);background:color-mix(in srgb,var(--surface) 88%,transparent);backdrop-filter:blur(10px);border:1px solid var(--border-default);border-radius:var(--radius-sm);box-shadow:var(--shadow-xs);font-size:var(--fs-caption);overflow-wrap:anywhere;pointer-events:none}
@media(max-width:900px){.three-graph-hint{display:none}}
@media(max-width:900px){.three-graph-canvas{min-height:320px}}
</style>
