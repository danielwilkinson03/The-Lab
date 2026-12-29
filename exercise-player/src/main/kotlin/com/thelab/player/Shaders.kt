package com.thelab.player

/**
 * The body is moved on the graphics card in two small passes that draw into textures. A pixel of these
 * textures is a vertex of the seamless skin: first its place, then its normal from the triangles around it.
 */
internal object Shaders {
    const val SKIN_WIDTH = 160
    const val BIND_WIDTH = 256
    const val PAIR_WIDTH = 512
    const val MAX_JOINTS = 32

    private const val HEAD = """#version 300 es
precision highp float;
precision highp int;
precision highp sampler2D;
precision highp usampler2D;
"""

    /** One triangle that covers the whole target. */
    const val COVER = HEAD + """
out vec2 vPlace;
void main() {
  vPlace = vec2(gl_VertexID == 1 ? 3.0 : -1.0, gl_VertexID == 2 ? 3.0 : -1.0);
  gl_Position = vec4(vPlace, 0.0, 1.0);
}"""

    const val POINTS = HEAD + """
uniform sampler2D uRest;
uniform sampler2D uBind;
uniform usampler2D uBones;
uniform usampler2D uSpans; // start in 20 bits, count in 11, and 1 for dual quaternions
uniform vec4 uRows[${3 * MAX_JOINTS}];
uniform vec4 uReal[$MAX_JOINTS];
uniform vec4 uDual[$MAX_JOINTS];
out vec4 oPoint;

void main() {
  ivec2 at = ivec2(gl_FragCoord.xy);
  uint span = texelFetch(uSpans, at, 0).r;
  int start = int(span & 0xfffffu);
  int end = start + int((span >> 20) & 0x7ffu);
  vec3 p = vec3(0.0);
  if ((span >> 31) == 1u) {
    vec4 q = vec4(0.0);
    vec4 d = vec4(0.0);
    for (int i = start; i < end; i++) {
      ivec2 k = ivec2(i % $BIND_WIDTH, i / $BIND_WIDTH);
      int j = int(texelFetch(uBones, k, 0).r);
      float w = texelFetch(uBind, k, 0).w;
      if (dot(q, uReal[j]) < 0.0) w = -w;
      q += w * uReal[j];
      d += w * uDual[j];
    }
    float s = 1.0 / max(length(q), 1e-12);
    q *= s;
    d *= s;
    vec3 rest = texelFetch(uRest, at, 0).xyz;
    p = rest + 2.0 * cross(q.xyz, cross(q.xyz, rest) + q.w * rest);
    p += 2.0 * (q.w * d.xyz - d.w * q.xyz + cross(q.xyz, d.xyz));
  } else {
    for (int i = start; i < end; i++) {
      ivec2 k = ivec2(i % $BIND_WIDTH, i / $BIND_WIDTH);
      int j = 3 * int(texelFetch(uBones, k, 0).r);
      vec4 b = texelFetch(uBind, k, 0);
      p += vec3(dot(uRows[j], b), dot(uRows[j + 1], b), dot(uRows[j + 2], b));
    }
  }
  oPoint = vec4(p, 1.0);
}"""

    const val NORMALS = HEAD + """
uniform sampler2D uPoints;
uniform usampler2D uRing; // start in 20 bits, then the count
uniform usampler2D uPairs;
out vec4 oNormal;

vec3 point(uint id) {
  int i = int(id);
  return texelFetch(uPoints, ivec2(i % $SKIN_WIDTH, i / $SKIN_WIDTH), 0).xyz;
}

void main() {
  ivec2 at = ivec2(gl_FragCoord.xy);
  uint ring = texelFetch(uRing, at, 0).r;
  int start = int(ring & 0xfffffu);
  int end = start + int(ring >> 20);
  vec3 p = texelFetch(uPoints, at, 0).xyz;
  vec3 n = vec3(0.0);
  for (int i = start; i < end; i++) {
    uvec2 pair = texelFetch(uPairs, ivec2(i % $PAIR_WIDTH, i / $PAIR_WIDTH), 0).rg;
    // In millimetres, because the triangles are small.
    n += cross((point(pair.x) - p) * 1000.0, (point(pair.y) - p) * 1000.0);
  }
  oNormal = vec4(n / max(length(n), 1e-12), 0.0);
}"""

    const val BODY = HEAD + """
layout(location = 0) in uint aWeld;
layout(location = 1) in vec2 aUv;
layout(location = 2) in float aPaint;
uniform sampler2D uPoints;
uniform sampler2D uNormals;
uniform mat4 uCamera;
out vec3 vPoint;
out vec3 vNormal;
out vec2 vUv;
out float vPaint;

void main() {
  int i = int(aWeld);
  ivec2 at = ivec2(i % $SKIN_WIDTH, i / $SKIN_WIDTH);
  vPoint = texelFetch(uPoints, at, 0).xyz;
  vNormal = texelFetch(uNormals, at, 0).xyz;
  vUv = aUv;
  vPaint = aPaint;
  gl_Position = uCamera * vec4(vPoint, 1.0);
}"""

    const val SOLID = HEAD + """
layout(location = 0) in vec3 aPoint;
layout(location = 1) in vec3 aNormal;
uniform mat4 uCamera;
uniform vec3 uMove;
uniform vec4 uTurn;
uniform vec3 uScale;
out vec3 vPoint;
out vec3 vNormal;

vec3 turn(vec3 p) {
  return p + 2.0 * cross(uTurn.xyz, cross(uTurn.xyz, p) + uTurn.w * p);
}

void main() {
  vPoint = turn(aPoint * uScale) + uMove;
  vNormal = turn(aNormal / uScale);
  gl_Position = uCamera * vec4(vPoint, 1.0);
}"""

    private const val COLOR = """
vec3 linear(vec3 c) {
  return mix(c / 12.92, pow((c + 0.055) / 1.055, vec3(2.4)), step(0.04045, c));
}

vec3 display(vec3 c) {
  c = clamp(c, 0.0, 1.0);
  return mix(c * 12.92, 1.055 * pow(c, vec3(1.0 / 2.4)) - 0.055, step(0.0031308, c));
}
"""

    private const val LIGHT = COLOR + """
uniform vec3 uEye;
uniform vec3 uRim;
in vec3 vPoint;
in vec3 vNormal;
out vec4 oColor;
const float PI = 3.14159265;

vec3 lamp(vec3 color, float rough, vec3 n, vec3 v, vec3 l, vec3 light) {
  float nl = dot(n, l);
  if (nl <= 0.0) return vec3(0.0);
  vec3 h = normalize(l + v);
  float nv = max(dot(n, v), 1e-3);
  float nh = max(dot(n, h), 0.0);
  float a = rough * rough;
  float a2 = a * a;
  float d = nh * nh * (a2 - 1.0) + 1.0;
  float shine = a2 / (PI * d * d) * 0.5 / (nl * sqrt(a2 + (1.0 - a2) * nv * nv) + nv * sqrt(a2 + (1.0 - a2) * nl * nl));
  float fresnel = 0.04 + 0.96 * pow(1.0 - max(dot(v, h), 0.0), 5.0);
  return (color / PI + shine * fresnel) * nl * light;
}

vec3 lit(vec3 color, float rough) {
  vec3 n = normalize(gl_FrontFacing ? vNormal : -vNormal);
  vec3 v = normalize(uEye - vPoint);
  vec3 sky = mix(vec3(0.485, 0.546, 0.624), vec3(1.0), 0.5 * n.y + 0.5) * 1.5;
  return color * sky / PI
    + lamp(color, rough, n, v, normalize(vec3(-2.5, 5.0, 3.5)), vec3(2.0))
    + lamp(color, rough, n, v, normalize(vec3(2.0, 2.0, -3.0)), uRim * 1.7)
    + lamp(color, rough, n, v, normalize(vec3(1.0, 0.0, 2.0)), vec3(0.45));
}
"""

    const val BODY_COLOR = HEAD + LIGHT + """
in vec2 vUv;
in float vPaint;
uniform sampler2D uPicture;
uniform vec3 uColor;
uniform vec3 uTint;
uniform float uGain;
uniform float uMost;

void main() {
  vec3 color = uColor * linear(texture(uPicture, vUv).rrr);
  color = mix(color, uTint, uMost * smoothstep(0.0, 1.0, clamp(vPaint * uGain, 0.0, 1.0)));
  oColor = vec4(display(lit(color, 0.6)), 1.0);
}"""

    const val SOLID_COLOR = HEAD + LIGHT + """
uniform vec3 uColor;
uniform float uRough;
uniform float uAlpha;

void main() {
  oColor = vec4(display(lit(uColor, uRough)), uAlpha);
}"""

    const val BACKDROP = HEAD + """
uniform vec3 uColor;
out vec4 oColor;
void main() {
  oColor = vec4(uColor, 1.0);
}"""

    const val FLOOR = HEAD + """
uniform mat4 uCamera;
out vec2 vSpot;
void main() {
  vSpot = vec2(gl_VertexID & 1, gl_VertexID >> 1);
  gl_Position = uCamera * vec4(2.5 * vSpot.x - 1.25, 0.0, 2.5 * vSpot.y - 1.25, 1.0);
}"""

    const val SHADOWS = HEAD + """
in vec2 vSpot;
uniform sampler2D uShadows;
out vec4 oColor;
void main() {
  oColor = vec4(0.0, 0.0, 0.0, texture(uShadows, vSpot).r);
}"""

    /** The surface of a pool. */
    const val WATER = HEAD + """
uniform mat4 uCamera;
uniform float uHeight;
void main() {
  gl_Position = uCamera * vec4((gl_VertexID & 1) == 0 ? -0.8 : 0.8, uHeight, gl_VertexID < 2 ? -1.65 : 1.65, 1.0);
}"""

    const val WATER_COLOR = HEAD + """
out vec4 oColor;
void main() {
  oColor = vec4(0.29, 0.64, 0.85, 0.32);
}"""
}
