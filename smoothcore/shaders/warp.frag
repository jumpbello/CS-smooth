#version 310 es
// Motion compensation: buat frame pada waktu uT di antara uPrev dan uCur
precision highp float;
precision highp sampler2D;
layout(binding = 0) uniform sampler2D uPrev;
layout(binding = 1) uniform sampler2D uCur;
layout(binding = 2) uniform sampler2D uVec;
layout(binding = 3) uniform sampler2D uScene;
uniform float uT;
uniform int uMode;        // 0 = asli, 1 = interpolasi, 2 = bandingkan (kiri asli)
uniform vec2 uLumaSize;
// efek video; semuanya 0 = tanpa perubahan
uniform float uBright;
uniform float uContrast;
uniform float uSat;
uniform float uWarm;
uniform float uSharp;
in vec2 vUv;
out vec4 color;

float diff(vec3 a, vec3 b) { return dot(abs(a - b), vec3(0.299, 0.587, 0.114)); }

vec4 grade(vec3 c, vec2 uv) {
    if (uSharp > 0.0) { // unsharp mask dari empat tetangga
        vec2 px = 1.0 / vec2(textureSize(uCur, 0));
        vec3 around = texture(uCur, uv + vec2(px.x, 0.0)).rgb + texture(uCur, uv - vec2(px.x, 0.0)).rgb
            + texture(uCur, uv + vec2(0.0, px.y)).rgb + texture(uCur, uv - vec2(0.0, px.y)).rgb;
        c += uSharp * (texture(uCur, uv).rgb - around * 0.25) * 2.0;
    }
    c = (c - 0.5) * (1.0 + uContrast) + 0.5 + uBright;
    c = mix(vec3(dot(c, vec3(0.299, 0.587, 0.114))), c, 1.0 + uSat);
    c *= vec3(1.0 + 0.15 * uWarm, 1.0 + 0.03 * uWarm, 1.0 - 0.18 * uWarm);
    return vec4(clamp(c, 0.0, 1.0), 1.0);
}

void main() {
    vec3 a0 = texture(uPrev, vUv).rgb;
    vec3 b0 = texture(uCur, vUv).rgb;
    if (uMode == 2 && abs(vUv.x - 0.5) < 0.0015) { color = vec4(1.0); return; }
    if (uMode == 2 && vUv.x < 0.5) { // sisi "asli": tanpa interpolasi dan tanpa efek
        color = vec4(uT >= 0.999 ? b0 : a0, 1.0);
        return;
    }
    if (uMode == 0) {
        color = grade(uT >= 0.999 ? b0 : a0, vUv);
        return;
    }
    if (texelFetch(uScene, ivec2(0), 0).x > 0.5) {    // ganti adegan: jangan dicampur
        color = grade(uT < 0.5 ? a0 : b0, vUv);
        return;
    }
    vec2 grid = vec2(textureSize(uVec, 0));
    vec2 v = texture(uVec, vUv * uLumaSize / (8.0 * grid)).xy / uLumaSize;
    vec3 a = texture(uPrev, vUv - uT * v).rgb;
    vec3 b = texture(uCur, vUv + (1.0 - uT) * v).rgb;
    float dm = diff(a, b);
    // kalau dua sisi tidak cocok (objek tertutup/terbuka), pakai satu sisi saja
    vec3 res = mix(mix(a, b, uT), uT < 0.5 ? a : b, smoothstep(0.08, 0.25, dm));
    // lindungi elemen diam (subtitle tempel, logo) di atas latar bergerak
    float still = (1.0 - smoothstep(0.01, 0.04, diff(a0, b0))) * smoothstep(0.02, 0.10, dm);
    color = grade(mix(res, mix(a0, b0, uT), still), vUv);
}
