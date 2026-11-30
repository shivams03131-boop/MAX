attribute vec4 position;
attribute vec2 uv;
varying vec2 vuv;
void main() {
    gl_Position = vec4(position.xy, 0.0, 1.0);
    vuv = uv;
}
