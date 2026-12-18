struct CameraUniform {
    view_proj: mat4x4<f32>,
};

@group(0) @binding(0)
var<uniform> camera: CameraUniform;

struct VertexIn {
    @location(0) position: vec3<f32>,
    @location(1) normal: vec3<f32>,
    @location(2) color: vec4<f32>,
};

struct VertexOut {
    @builtin(position) clip_pos: vec4<f32>,
    @location(0) color: vec4<f32>,
    @location(1) normal: vec3<f32>,
};

@vertex
fn vs_main(in: VertexIn) -> VertexOut {
    var out: VertexOut;
    out.clip_pos = camera.view_proj * vec4<f32>(in.position, 1.0);
    out.color = in.color;
    out.normal = in.normal;
    return out;
}

@fragment
fn fs_main(in: VertexOut) -> @location(0) vec4<f32> {
    // Emissive primitives pass a zero normal (0,0,0) so beams, trails, and shields glow unshaded.
    let n_len = length(in.normal);
    if (n_len < 0.1) {
        return in.color;
    }
    let n = in.normal / n_len;
    let sun_dir = normalize(vec3<f32>(0.65, 0.72, 0.28));
    let rim_dir = normalize(vec3<f32>(-0.55, 0.40, -0.72));
    let ndl = max(dot(n, sun_dir), 0.0);
    let rim = max(dot(n, rim_dir), 0.0) * 0.35;
    let lit = vec3<f32>(0.22, 0.25, 0.31)
        + vec3<f32>(1.05, 0.92, 0.76) * ndl
        + vec3<f32>(0.25, 0.72, 0.95) * rim;
    return vec4<f32>(in.color.rgb * lit, in.color.a);
}
