package com.thelab.player

/** The programs for the graphics card. */
internal object Shaders {
    private const val HEAD = """#version 300 es
precision highp float;
precision highp int;
precision highp sampler2D;
"""

    /** One triangle that covers the whole target. */
    const val COVER = HEAD + """
out vec2 vPlace;
void main() {
  vPlace = vec2(gl_VertexID == 1 ? 3.0 : -1.0, gl_VertexID == 2 ? 3.0 : -1.0);
  gl_Position = vec4(vPlace, 0.0, 1.0);
}"""

    const val BODY = HEAD + """
layout(location = 0) in vec3 aPoint;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in vec2 aUv;
layout(location = 3) in float aPaint;
uniform mat4 uCamera;
out vec3 vPoint;
out vec3 vNormal;
out vec2 vUv;
out float vPaint;

void main() {
  vPoint = aPoint;
  vNormal = aNormal;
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
