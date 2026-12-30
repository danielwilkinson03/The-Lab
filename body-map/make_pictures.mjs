/*
 * Draws the front and back of the body map in feature/workouts/src/main/assets/body/ from the 3D figure of
 * human-muscle-rig (CC BY 4.0, see core/src/main/assets/licenses/human-muscle-rig-CC-BY-4.0.txt).
 *
 * Needs `npm install three@0.185 playwright` somewhere, and human-muscle-rig-male-1.2.0.zip from
 * https://github.com/robin38n/human-muscle-rig/releases/tag/v1.2.0, unpacked. Then, from the folder with node_modules:
 *   node <this file> <unpacked folder> <repo>/feature/workouts/src/main/assets/body
 *
 * Each picture holds three numbers per pixel, not colors: red is how light it is, green which muscle it is (its place
 * in MUSCLES, from 1), and blue how much of the pixel the body covers. The app makes the colors.
 */
import { createServer } from "node:http";
import { createRequire } from "node:module";
import { readFileSync, writeFileSync, mkdirSync } from "node:fs";
import { extname, join, resolve } from "node:path";

const { chromium } = createRequire(join(process.cwd(), "x.js"))("playwright");
const [figure, out] = process.argv.slice(2).map((p) => resolve(p));
const HEIGHT = 1400; // Pixels from head to toe: about as large as the page shows it on a Pixel 9 Pro.
const FINER = 4; // Drawn this many times larger first, for smooth edges.

/**
 * In the order of `Muscle` in core/data/WorkoutKinds.kt. Structures without a side, or whole groups after "group:".
 * The middle and lower part of the trapezius count as upper back, because that is what rows train and what the app
 * calls it. "Traps" are what shrugs train. The lower back lies under a flat tendon, which
 * gets its color. The serratus has no name in the app, so it stays gray.
 */
const MUSCLES = {
  chest: ["group:chest"],
  front_delts: ["deltoid_anterior"],
  side_delts: ["deltoid_lateral"],
  rear_delts: ["deltoid_posterior"],
  triceps: ["group:triceps"],
  biceps: ["group:biceps"],
  forearms: ["group:forearm_flexors", "group:forearm_extensors"],
  lats: ["group:lats"],
  upper_back: ["group:upper_back", "infraspinatus", "teres_minor", "supraspinatus", "trapezius_middle", "trapezius_lower"],
  traps: ["trapezius_upper"],
  lower_back: ["group:lower_back", "thoracolumbar_fascia"],
  abs: ["group:abs"],
  obliques: ["group:obliques"],
  hip_flexors: ["group:hip_flexors"],
  quads: ["group:quads"],
  hamstrings: ["group:hamstrings"],
  glutes: ["gluteus_maximus"],
  adductors: ["group:adductors"],
  abductors: ["gluteus_medius", "gluteus_minimus", "group:hip_abductors"],
  calves: ["group:calves", "group:deep_calf"],
  shins: ["group:shins", "group:peroneals"],
  neck: ["group:neck"],
};

const about = JSON.parse(readFileSync(join(figure, "human-muscle-rig.json"), "utf8"));
const muscleOf = {};
Object.values(MUSCLES).forEach((parts, i) => {
  for (const part of parts) {
    const found = about.structures.filter((s) => (part.startsWith("group:") ? s.group === part.slice(6) : s.base === part) && !(s.cell in muscleOf));
    if (!found.length) throw new Error(`The figure has no ${part}`);
    for (const s of found) muscleOf[s.cell] = i + 1;
  }
});
// Where a deep muscle lies under another one, the surface has a cell of its own. It belongs to the muscle on top.
const cellOf = Object.fromEntries(about.structures.map((s) => [s.id, s.cell]));
for (const patch of about.patches) if (muscleOf[cellOf[patch.covering]]) muscleOf[patch.cell] = muscleOf[cellOf[patch.covering]];

const page = `<script type="importmap">{"imports":{"three":"/three/build/three.module.js"}}</script><script type="module">
import * as THREE from "three";
import { GLTFLoader } from "/three/examples/jsm/loaders/GLTFLoader.js";
const muscleOf = ${JSON.stringify(muscleOf)}, HEIGHT = ${HEIGHT}, FINER = ${FINER};
const { scene: body } = await new GLTFLoader().loadAsync("/figure/human-muscle-rig.glb");
const table = new Uint8Array(512 * 4);
for (const [cell, muscle] of Object.entries(muscleOf)) table[cell * 4] = muscle;
const ids = new THREE.DataTexture(table, 512, 1); ids.needsUpdate = true;
const material = (muscles) => new THREE.ShaderMaterial({
  side: THREE.DoubleSide, uniforms: { ids: { value: ids }, muscles: { value: muscles } },
  vertexShader: \`#include <common>
    #include <skinning_pars_vertex>
    varying vec2 cell; varying vec3 n;
    void main() {
      cell = uv;
      #include <beginnormal_vertex>
      #include <skinbase_vertex>
      #include <skinnormal_vertex>
      #include <begin_vertex>
      #include <skinning_vertex>
      n = normalize(normalMatrix * objectNormal);
      gl_Position = projectionMatrix * modelViewMatrix * vec4(transformed, 1.0);
    }\`,
  // The figure has the shade of its folds baked in, as the height in its palette.
  fragmentShader: \`varying vec2 cell; varying vec3 n; uniform sampler2D ids; uniform bool muscles;
    void main() {
      float c = floor(cell.x * 512.0), id = floor(texture2D(ids, vec2((c + 0.5) / 512.0, 0.5)).r * 255.0 + 0.5);
      if (muscles) { gl_FragColor = vec4(id / 255.0, 0.0, 0.0, 1.0); return; }
      vec3 m = normalize(gl_FrontFacing ? n : -n);
      float folds = clamp((cell.y * 8.0 - 0.5) / 7.0, 0.0, 1.0);
      float key = max(dot(m, normalize(vec3(-0.45, 0.75, 0.75))), 0.0), fill = max(dot(m, normalize(vec3(0.8, 0.1, 0.6))), 0.0);
      float light = (0.20 + 0.72 * key + 0.20 * fill) * mix(0.30, 1.0, folds) + 0.25 * pow(1.0 - max(m.z, 0.0), 3.0) * folds;
      gl_FragColor = vec4(vec3(clamp(pow(light, 0.8), 0.0, 1.0)), 1.0);
    }\`,
});
const scene = new THREE.Scene(); scene.add(body); body.updateMatrixWorld(true);
const box = new THREE.Box3();
body.traverse((o) => { if (o.isSkinnedMesh) { o.frustumCulled = false; o.computeBoundingBox(); box.union(o.boundingBox.clone().applyMatrix4(o.matrixWorld)); } });
const size = box.getSize(new THREE.Vector3()), middle = box.getCenter(new THREE.Vector3()), pad = 1.012;
const h = HEIGHT, w = Math.ceil(HEIGHT * size.x / size.y / 2) * 2;
const renderer = new THREE.WebGLRenderer({ preserveDrawingBuffer: true, alpha: true });
renderer.outputColorSpace = THREE.LinearSRGBColorSpace; renderer.setClearColor(0, 0);
// In strips, because a whole picture this fine is larger than some graphics cards allow.
const STRIP = 100; renderer.setSize(w * FINER, STRIP * FINER);
const gl = renderer.getContext();
window.draw = (back) => {
  const y = size.y * pad / 2, x = y * w / h, camera = new THREE.OrthographicCamera(-x, x, y, -y, 0.1, 20);
  camera.position.set(middle.x, middle.y, middle.z + (back ? -5 : 5)); camera.lookAt(middle);
  const canvas = Object.assign(document.createElement("canvas"), { width: w, height: h }), g = canvas.getContext("2d"), picture = g.createImageData(w, h);
  for (let top = 0; top < h; top += STRIP) {
    camera.setViewOffset(w, h, 0, top, w, STRIP); camera.updateProjectionMatrix();
    const [light, muscle] = [false, true].map((muscles) => {
      body.traverse((o) => { if (o.isMesh) o.material = material(muscles); }); renderer.render(scene, camera);
      const pixels = new Uint8Array(w * FINER * STRIP * FINER * 4);
      gl.readPixels(0, 0, w * FINER, STRIP * FINER, gl.RGBA, gl.UNSIGNED_BYTE, pixels); return pixels;
    });
    for (let r = 0; r < STRIP && top + r < h; r++) for (let c = 0; c < w; c++) {
      let sum = 0, covered = 0; const votes = {};
      for (let a = 0; a < FINER; a++) for (let b = 0; b < FINER; b++) {
        const i = (((STRIP - 1 - r) * FINER + a) * w * FINER + c * FINER + b) * 4;
        if (!light[i + 3]) continue;
        covered++; sum += light[i]; votes[muscle[i]] = (votes[muscle[i]] ?? 0) + 1;
      }
      const o = ((top + r) * w + c) * 4;
      picture.data[o + 3] = 255;
      if (!covered) continue;
      picture.data[o] = Math.round(sum / covered);
      picture.data[o + 1] = +Object.entries(votes).sort((a, b) => b[1] - a[1])[0][0];
      picture.data[o + 2] = Math.round(covered * 255 / FINER / FINER);
    }
  }
  g.putImageData(picture, 0, 0); return canvas.toDataURL("image/png").split(",")[1];
};
window.ready = true;
</script>`;

const types = { ".js": "text/javascript", ".glb": "model/gltf-binary" };
const server = createServer((request, response) => {
  if (request.url === "/") return response.writeHead(200, { "content-type": "text/html" }).end(page);
  const path = request.url.startsWith("/three/") ? join(process.cwd(), "node_modules", request.url) : join(figure, request.url.replace("/figure/", ""));
  try { response.writeHead(200, { "content-type": types[extname(path)] ?? "" }).end(readFileSync(path)); } catch { response.end(); }
}).listen(0, "127.0.0.1");
await new Promise((done) => server.once("listening", done));
const browser = await chromium.launch({ args: ["--use-gl=angle", "--use-angle=swiftshader", "--enable-unsafe-swiftshader"] });
const tab = await browser.newPage();
tab.on("pageerror", (e) => console.error(e)); tab.on("console", (m) => m.type() === "error" && console.error(m.text()));
await tab.goto(`http://127.0.0.1:${server.address().port}/`);
await tab.waitForFunction("window.ready", null, { timeout: 60000 });
mkdirSync(out, { recursive: true });
for (const side of ["front", "back"]) writeFileSync(join(out, `${side}.png`), Buffer.from(await tab.evaluate((back) => window.draw(back), side === "back"), "base64"));
await browser.close(); server.close();
