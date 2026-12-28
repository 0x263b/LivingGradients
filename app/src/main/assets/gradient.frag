// One gradient. GradientRenderer puts "#version 300 es", SHAPE and SURFACE above this text, so each
// combination compiles to its own small program. SHAPE and SURFACE are positions in Style.kt's lists.
//
// Colors are mixed in OKLab, which keeps blends clean (blue to cream never turns gray).
// All motion comes from sin and cos of u_phase times a multiple of 0.05, so u_phase can wrap at
// 40 pi without a jump. Keep to that rule when adding motion.
precision highp float;
precision highp int;

uniform vec2 u_res;     // size of the picture, in pixels
uniform float u_unit;   // pixels per dp times the pattern size, for patterns measured in pixels
uniform float u_pattern; // pattern size alone, 1 = normal, for the smooth surfaces
uniform float u_phase;  // time
uniform float u_size;   // 1 = normal
uniform float u_tex;    // surface strength, 1 = normal
uniform float u_shift;  // home-screen swipe, -1..1
uniform float u_alpha;  // for fading between styles
uniform vec3 u_pal[5];  // background, then colors 1-4, in OKLab
out vec4 o_color;

const float TAU = 6.2831853;

// ---- helpers

float wave(float speed, float offset) { return sin(u_phase * speed + offset); }

vec2 hash(ivec2 cell) {
    uvec2 v = uvec2(cell) * 1664525u + 1013904223u;
    v.x += v.y * 1664525u;
    v.y += v.x * 1664525u;
    v ^= v >> 16u;
    v.x += v.y * 1664525u;
    v.y += v.x * 1664525u;
    v ^= v >> 16u;
    return vec2(v & 0xffffu) / 65535.0;
}

float noise(vec2 p) {
    vec2 i = floor(p), f = p - i;
    f = f * f * f * (f * (f * 6.0 - 15.0) + 10.0);
    ivec2 c = ivec2(i);
    return mix(mix(hash(c).x, hash(c + ivec2(1, 0)).x, f.x),
               mix(hash(c + ivec2(0, 1)).x, hash(c + ivec2(1, 1)).x, f.x), f.y);
}

float fbm(vec2 p) {
    float sum = 0.0, size = 0.533;
    for (int i = 0; i < 4; i++) {
        sum += size * noise(p);
        p = mat2(1.6, 1.2, -1.2, 1.6) * p + 7.3;
        size *= 0.5;
    }
    return sum;
}

vec2 turn(vec2 p, float a) {
    float c = cos(a), s = sin(a);
    return vec2(c * p.x - s * p.y, s * p.x + c * p.y);
}

vec3 toRgb(vec3 lab) {
    vec3 r = vec3(lab.x + 0.3963377774 * lab.y + 0.2158037573 * lab.z,
                  lab.x - 0.1055613458 * lab.y - 0.0638541728 * lab.z,
                  lab.x - 0.0894841775 * lab.y - 1.2914855480 * lab.z);
    r = r * r * r;
    vec3 c = clamp(vec3(4.0767416621 * r.x - 3.3077115913 * r.y + 0.2309699292 * r.z,
                       -1.2684380046 * r.x + 2.6097574011 * r.y - 0.3413193965 * r.z,
                       -0.0041960863 * r.x - 0.7034186147 * r.y + 1.7076147010 * r.z), 0.0, 1.0);
    return mix(12.92 * c, 1.055 * pow(max(c, 0.0031308), vec3(1.0 / 2.4)) - 0.055, step(0.0031308, c));
}

/** The four colors in order, t = 0..1. */
vec3 ramp(float t) {
    t = clamp(t, 0.0, 1.0) * 3.0;
    vec3 c = mix(u_pal[1], u_pal[2], smoothstep(0.0, 1.0, t));
    c = mix(c, u_pal[3], smoothstep(1.0, 2.0, t));
    return mix(c, u_pal[4], smoothstep(2.0, 3.0, t));
}

/** Background, the four colors, background again: t = 0..1. */
vec3 band(float t) {
    float inside = smoothstep(0.0, 0.24, t) * (1.0 - smoothstep(0.80, 1.0, t));
    return mix(u_pal[0], ramp((t - 0.17) / 0.68), inside);
}

// ---- shapes: the color at p, where the short side of the screen runs from -0.5 to 0.5

vec3 field(vec2 p) {
    p.x += u_shift * 0.16;
    p /= u_size;

#if SHAPE == 0 // linear
    p = turn(p, 0.42 + 0.10 * wave(0.10, 0.0));
    float bend = 0.10 * sin(p.x * 2.6 + u_phase * 0.35) + 0.05 * sin(p.x * 5.1 - u_phase * 0.25 + 1.0);
    return band(fract(p.y * 0.62 + bend + 0.42 + u_phase * 0.15 / TAU));

#elif SHAPE == 1 // radial
    vec2 center = vec2(0.14 * wave(0.20, 0.0), -0.62 + 0.07 * wave(0.30, 1.0));
    vec2 d = p - center;
    float r = length(d);
    float ripple = 0.035 * sin(atan(d.y, d.x) * 3.0 + u_phase * 0.25);
    return band(1.0 - (r + ripple * r - 0.22 - 0.05 * wave(0.45, 0.0)) / 0.98);

#elif SHAPE == 2 // mesh
    vec2 reach = 0.5 * u_res / min(u_res.x, u_res.y);
    p += 0.13 * vec2(sin(p.y * 4.3 + u_phase * 0.30), sin(p.x * 4.9 - u_phase * 0.25));
    vec3 sum = u_pal[0] * 0.02;
    float total = 0.02;
    for (int i = 0; i < 4; i++) {
        float k = float(i);
        vec2 home = vec2(mod(k, 2.0) * 1.1 - 0.55, 0.78 - k * 0.52);
        vec2 at = reach * (home + 0.42 * vec2(wave(0.20 + 0.05 * k, k * 2.1), wave(0.35 - 0.05 * k, k * 1.3 + 2.0)));
        vec2 d = p - at;
        float w = exp(-dot(d, d) * (13.0 - 1.2 * k));
        sum += u_pal[i + 1] * w;
        total += w;
    }
    return sum / total;

#elif SHAPE == 3 // ribbon: three folded strips, back to front, each sharp on one edge and fading on the other
    p = turn(p, -0.95);
    vec3 c = u_pal[0];
    float shade = 0.55 * (1.0 - 0.85 * smoothstep(0.35, 0.85, c.x)); // a bright background needs less shadow
    for (int i = 0; i < 3; i++) {
        float k = float(i);
        float middle = (k - 1.0) * 0.40 + 0.15 * sin(p.x * (1.9 + 0.4 * k) + u_phase * (0.25 + 0.05 * k) + k * 2.2)
                     + 0.05 * sin(p.x * 4.7 - u_phase * 0.35 + k);
        float twist = sin(p.x * (1.5 + 0.35 * k) - u_phase * 0.20 + k * 1.7);
        float width = 0.50 + 0.17 * twist;
        float v = (p.y - middle) / width + 0.5;
        float cover = smoothstep(0.0, 0.012 / width, v) * (1.0 - smoothstep(0.66, 1.15, v));
        vec3 strip = ramp(v * 1.28 + 0.10 * twist - 0.06) * (0.90 + 0.12 * sin(v * 3.6 + twist * 1.5));
        c *= 1.0 - shade * smoothstep(-0.45, 0.0, v) * (1.0 - smoothstep(0.0, 0.3, v)); // shadow it casts
        c = mix(c, strip, cover);
    }
    return c;

#elif SHAPE == 4 // plume: enters wide from one side and tapers away
    p = turn(p, 0.62);
    float bend = 0.15 * sin(p.x * 4.4 + u_phase * 0.25 + 0.6) + 0.05 * sin(p.x * 7.3 - u_phase * 0.35);
    float slope = 0.66 * cos(p.x * 4.4 + u_phase * 0.25 + 0.6) + 0.365 * cos(p.x * 7.3 - u_phase * 0.35);
    float along = smoothstep(-0.70, 0.42, p.x);
    float d = (p.y - 0.06 - bend) / sqrt(1.0 + slope * slope);
    float w = mix(0.36, 0.15, along) * (d > 0.0 ? 1.0 + 0.45 * wave(0.20, 1.0) * along + 0.3 * along : 0.80);
    float e = abs(d) / w;
    float cover = exp(-pow(e, 2.6) * 1.5) * (1.0 - smoothstep(0.26, 0.62, p.x + d * 0.5));
    return mix(u_pal[0], ramp(along * 0.86 + 0.36 * min(e, 1.2) * (1.0 - along) + 0.16 * along * d / w), cover);

#elif SHAPE == 5 // orb: a soft ball, lit along its lower rim and falling into shade on the far side
    vec2 center = vec2(0.13 + 0.05 * wave(0.20, 0.0), 0.16 + 0.07 * wave(0.25, 2.0));
    vec2 d = (p - center) / 0.55;
    float r = length(d);
    float turnAngle = 0.35 * wave(0.15, 0.0);
    vec2 to = turn(d, turnAngle);
    float low = smoothstep(0.55, -0.9, to.y + to.x * 0.45);
    float blur = mix(0.42, 0.10, low);
    float cover = 1.0 - smoothstep(1.0 - blur, 1.0 + blur * 0.8, r);
    float across = to.x * 0.40 + to.y * 0.12 + 0.36;
    vec3 c = ramp(0.72 - across * 0.95);
    float rim = smoothstep(0.52, 1.02, r) * smoothstep(0.75, -0.55, to.x * 0.8 + to.y * 0.55);
    c = mix(c, u_pal[4], rim * 0.92);
    return mix(u_pal[0], c, cover);

#elif SHAPE == 6 // cascade: a broad fall whose crisp edge switches sides at every bend
    float k = p.y * 3.5 + u_phase * 0.25;
    float sway = 0.17 * sin(k) + 0.03 * sin(p.y * 6.3 - u_phase * 0.30);
    float slope = 0.595 * cos(k) + 0.19 * cos(p.y * 6.3 - u_phase * 0.30);
    float d = (p.x - sway) / sqrt(1.0 + slope * slope);
    float side = 0.5 + 0.5 * sin(k + 0.5);
    float w = d > 0.0 ? mix(0.36, 0.07, side) : mix(0.07, 0.36, side);
    float e = abs(d) / w;
    float cover = exp(-pow(e, mix(3.2, 1.7, smoothstep(0.07, 0.36, w)))) * smoothstep(-0.98, -0.42, p.y);
    float along = smoothstep(1.0, -0.75, p.y);
    float across = clamp(d / 0.32 + 0.5, 0.0, 1.0);
    return mix(u_pal[0], ramp(along * 0.95 + (across - 0.5) * 0.62), cover);

#else // swirl: one long arm winding in, crisp inside and soft outside
    vec2 d = p - vec2(0.03 * wave(0.20, 0.0), 0.04 + 0.05 * wave(0.25, 1.0));
    float r = length(d);
    float a = atan(d.y, d.x);
    float wind = 2.9 * log(r + 0.03);
    float u = fract((a - wind - u_phase * 0.15) / TAU);
    float edge = 0.03 + 0.012 / (r + 0.03);
    float cover = smoothstep(0.0, edge, u) * exp(-pow(u / 0.52, 3.0));
    cover *= smoothstep(0.02, 0.13, r) * (1.0 - smoothstep(0.50, 0.98, r));
    float t = 0.5 + 0.5 * sin(a + wind * 0.5 + 0.8 - u_phase * 0.10);
    return mix(u_pal[0], ramp(t * 0.85 + u * 0.35), cover);
#endif
}

// ---- surfaces: what the gradient is made of

/** 1 on a light, paper-like background, 0 on a dark one. */
float paper() { return smoothstep(0.75, 0.90, u_pal[0].x); }

/** A slow circular drift, for noise that has to move but also has to loop. */
vec2 drift(float radius) { return radius * vec2(cos(u_phase * 0.05), sin(u_phase * 0.05)); }

vec3 surface(vec2 px, vec2 p, float scale) {
#if SURFACE == 0 // ribbed glass: each rib is a lens that squeezes what lies behind it
    float w = 26.0 * u_unit;
    float u = fract(px.x / w) * 2.0 - 1.0;
    float bulge = u * abs(u);
    vec3 c = field(p + vec2(-bulge * 0.17, bulge * 0.05) * u_tex);
    c *= max(1.0 - 0.17 * smoothstep(0.35, 1.0, u) * u_tex, 0.0);
    c.x += 0.07 * smoothstep(0.55, 0.95, -u) * u_tex * (0.35 + c.x);
    return c;

#elif SURFACE == 1 // smoke
    vec2 q = p * 2.1 / u_pattern + drift(5.0);
    vec2 curl = vec2(fbm(q), fbm(q + vec2(5.2, 1.3))) - 0.5;
    vec2 fold = vec2(fbm(q * 1.3 + curl * 3.4 + 3.1 - drift(3.0)), fbm(q * 1.3 + curl * 3.4 + 9.7)) - 0.5;
    vec3 c = field(p + (curl * 0.38 + fold * 0.42) * u_tex * min(u_pattern, 1.6));
    float haze = smoothstep(-0.22, 0.24, fold.x + curl.y * 0.6);
    return mix(c, mix(u_pal[0], c, haze), min(0.72 * u_tex, 1.0));

#elif SURFACE == 2 // liquid metal: reflections bunch up where the surface bends
    float h[3];
    for (int i = 0; i < 3; i++) {
        vec2 a = p + 0.012 * u_pattern * vec2(i == 1, i == 2);
        vec2 q = a * 1.5 / (u_size * u_pattern) + drift(3.0);
        q += 0.55 * u_tex * vec2(sin(q.y * 2.1 + u_phase * 0.20), cos(q.x * 2.4 - u_phase * 0.15));
        h[i] = noise(q * 1.2) + 0.35 * noise(q * 2.3 + 4.0);
    }
    vec2 slope = vec2(h[1] - h[0], h[2] - h[0]) / 0.012;
    vec3 n = normalize(vec3(-slope * 0.75 * u_tex, 1.0));
    vec3 c = field(p + n.xy * 0.34);
    float mirror = 0.5 + 0.5 * sin(n.y * 5.0 + n.x * 3.4 + h[0] * 8.0);
    c = c * (0.36 + 0.80 * mirror) + vec3(0.06 * mirror, 0.0, 0.0);
    float shine = pow(max(dot(n, normalize(vec3(-0.45, 0.6, 0.75))), 0.0), 26.0);
    return mix(c, vec3(0.98, c.yz * 0.15), min(shine * 0.85, 1.0));

#elif SURFACE == 3 // halftone
    float w = 7.5 * u_unit;
    vec2 g = turn(px, 0.42) / w;
    vec2 cell = floor(g) + 0.5;
    vec3 c = field((turn(cell * w, -0.42) - 0.5 * u_res) / scale);
    float ink = clamp(distance(c, u_pal[0]) * 1.5, 0.0, 1.0);
    float r = mix(0.72, sqrt(ink) * 0.66, min(u_tex, 1.0)) * (1.0 - 0.18 * max(u_tex - 1.0, 0.0));
    float edge = 0.8 / w;
    float dot_ = 1.0 - smoothstep(r - edge, r + edge, length(g - cell));
    c.x = min(c.x * 1.06, 1.0);
    return mix(u_pal[0], c, dot_);

#elif SURFACE == 4 // dither: only the five palette colors, mixed by an 8 x 8 ordered pattern
    float w = max(1.0, floor(2.5 * u_unit + 0.5));
    vec2 cell = floor(px / w);
    vec3 c = field(((cell + 0.5) * w - 0.5 * u_res) / scale);
    ivec2 b = ivec2(cell) & 7;
    int x = b.x ^ b.y, y = b.y;
    int rank = ((x & 1) << 5) | ((y & 1) << 4) | ((x & 2) << 2) | ((y & 2) << 1) | ((x & 4) >> 1) | ((y & 4) >> 2);
    float limit = (float(rank) + 0.5) / 64.0;
    // Nudge the color toward dark or light by the pattern, then snap to the closest palette color.
    // Plain paper gets no nudge, or it would pick up specks of the nearest color.
    float nudge = mix(1.0, smoothstep(0.0, 0.08, distance(c, u_pal[0])), paper());
    vec3 nudged = c + vec3(0.34, 0.10, 0.10) * (limit - 0.5) * nudge;
    vec3 dithered = u_pal[0];
    for (int i = 1; i < 5; i++) if (distance(nudged, u_pal[i]) < distance(nudged, dithered)) dithered = u_pal[i];
    return mix(c, dithered, min(u_tex, 1.0));

#elif SURFACE == 5 // pixel
    float w = 15.0 * u_unit;
    vec2 cell = floor(px / w), f = fract(px / w);
    vec2 h = hash(ivec2(cell));
    vec3 c = field(((cell + 0.5) * w - 0.5 * u_res) / scale + (h - 0.5) * 0.07 * u_tex);
    float twinkle = 0.5 + 0.5 * sin(u_phase * 0.60 + h.x * TAU);
    c *= 1.0 + (h.y - 0.5) * 0.24 * u_tex * twinkle;
    vec2 rim = min(f, 1.0 - f) * w;
    c *= 1.0 - 0.22 * min(u_tex, 1.5) * (1.0 - smoothstep(0.0, 1.2 * u_unit, min(rim.x, rim.y)));
    return c;

#elif SURFACE == 6 // thread: fine strands laid side by side, each catching a slightly different color
    vec2 g = turn(px, 0.5);
    g.y += 9.0 * u_unit * sin(g.x / (95.0 * u_unit) + u_phase * 0.15);
    float w = 3.2 * u_unit;
    float strand = floor(g.y / w);
    vec2 h = hash(ivec2(int(strand), 17));
    float f = fract(g.y / w) * 2.0 - 1.0;
    vec3 c = field(p + turn(vec2((h.x - 0.5) * 0.30 * u_tex, 0.0), -0.5));
    float round_ = sqrt(max(1.0 - f * f, 0.0));
    float sheen = 0.5 + 0.5 * sin(g.x / (38.0 * u_unit) + h.y * TAU);
    c *= mix(1.0, (0.42 + 0.68 * round_) * (0.90 + 0.22 * sheen), min(u_tex, 1.4));
    return c;

#elif SURFACE == 7 // grain
    vec2 h = hash(ivec2(px / max(1.0, 0.6 * u_unit)));
    vec2 h2 = hash(ivec2(px / max(1.0, 0.6 * u_unit)) + 911);
    vec3 c = field(p + (h - 0.5) * 0.13 * u_tex);
    c.x += (h2.x + h2.y - 1.0) * 0.11 * u_tex * (0.35 + c.x);
    return c;

#elif SURFACE == 8 // silk
    vec2 q = turn(p, 0.7) * 1.5 / (u_size * u_pattern);
    q += 0.32 * vec2(sin(q.y * 2.3 + u_phase * 0.20), sin(q.x * 1.9 - u_phase * 0.25));
    q += 0.18 * vec2(sin(q.y * 4.1 - u_phase * 0.15 + 1.0), sin(q.x * 3.7 + u_phase * 0.20));
    float a = q.x * 6.5 + 1.8 * sin(q.y * 1.7);
    float fold = 0.5 + 0.5 * sin(a);
    vec3 c = field(p + vec2(cos(a), sin(a * 0.7)) * 0.055 * u_tex * min(u_pattern, 1.6));
    float weave = 0.5 + 0.5 * sin(dot(px, vec2(0.8, 0.6)) / (0.9 * u_unit));
    float dim = mix(0.50, 0.86, paper()); // folds in paper cast lighter shadows
    c *= mix(1.0, dim + (1.16 - dim) * fold * fold * (3.0 - 2.0 * fold), min(u_tex, 1.6) * 0.8);
    c.x += (0.13 * pow(fold, 9.0) + 0.012 * (weave - 0.5)) * u_tex * (0.25 + c.x);
    return c;

#else // clean
    return field(p);
#endif
}

void main() {
    float scale = min(u_res.x, u_res.y);
    vec2 px = gl_FragCoord.xy;
    vec3 rgb = toRgb(surface(px, (px - 0.5 * u_res) / scale, scale));
    // Less than one brightness step of noise, which hides banding in slow blends.
    vec2 h = hash(ivec2(px) + 77);
    o_color = vec4(rgb + (h.x + h.y - 1.0) / 255.0, u_alpha);
}
