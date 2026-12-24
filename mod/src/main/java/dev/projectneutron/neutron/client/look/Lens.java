package dev.projectneutron.neutron.client.look;

import org.joml.Matrix4f;

/**
 * The game's projection in two halves. It also holds how the picture sways while the watcher walks or is hit, and whoever leaves that out finds each
 * place beside where it is.
 *
 * @param wide   half the width of the picture one block away, and {@code high}: half its height
 * @param depthA with {@code depthB} what turns a depth into blocks: {@code depthB / (depth + depthA)}, the depth from -1 to 1
 * @param sways  from the camera's space into that where the picture is upright and its middle lies straight ahead
 */
record Lens(float wide, float high, float depthA, float depthB, Matrix4f sways) {
    static Lens of(Matrix4f all) {
        float x = (float) Math.sqrt(all.m00() * all.m00() + all.m10() * all.m10() + all.m20() * all.m20());
        float y = (float) Math.sqrt(all.m01() * all.m01() + all.m11() * all.m11() + all.m21() * all.m21());
        // The last row is how far ahead a place lies, and the third one is made of it and of a constant.
        float a = -(all.m02() * all.m03() + all.m12() * all.m13() + all.m22() * all.m23()) / (all.m03() * all.m03() + all.m13() * all.m13() + all.m23() * all.m23());
        return new Lens(1.0f / x, 1.0f / y, a, all.m32() + a * all.m33(), new Matrix4f(
            all.m00() / x, all.m01() / y, -all.m03(), 0.0f, all.m10() / x, all.m11() / y, -all.m13(), 0.0f,
            all.m20() / x, all.m21() / y, -all.m23(), 0.0f, all.m30() / x, all.m31() / y, -all.m33(), 1.0f));
    }
}
