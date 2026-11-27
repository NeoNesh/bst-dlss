package dev.bstdlss;

import dev.bstdlss.render.Matrix4;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class MatrixTest {

    @Test
    public void testIdentityReprojectionWhenStationary() {
        Matrix4 m = Matrix4.computeClipToPrevClip(
            70.0f, 16.0f / 9.0f, 0.05f, 1000.0f,
            45.0f, 10.0f, 100.0f, 64.0f, -200.0f,
            45.0f, 10.0f, 100.0f, 64.0f, -200.0f
        );

        for (int row = 0; row < 4; row++) {
            for (int col = 0; col < 4; col++) {
                float expected = (row == col) ? 1.0f : 0.0f;
                assertEquals(expected, m.m[col * 4 + row], 1e-4f, "Mismatch at (" + row + ", " + col + ")");
            }
        }
    }

    @Test
    public void testPerspectiveInversion() {
        Matrix4 p = Matrix4.perspective(70.0f, 1.777f, 0.05f, 1000.0f);
        Matrix4 inv = Matrix4.inversePerspective(70.0f, 1.777f, 0.05f, 1000.0f);
        Matrix4 prod = Matrix4.multiply(p, inv);

        for (int row = 0; row < 4; row++) {
            for (int col = 0; col < 4; col++) {
                float expected = (row == col) ? 1.0f : 0.0f;
                assertEquals(expected, prod.m[col * 4 + row], 1e-3f, "P * P^-1 mismatch at (" + row + ", " + col + ")");
            }
        }
    }

    @Test
    public void testCameraYawReprojection() {
        // Player turns right by 5 degrees (currYaw = 50, prevYaw = 45)
        Matrix4 m = Matrix4.computeClipToPrevClip(
            70.0f, 1.777f, 0.05f, 1000.0f,
            50.0f, 0.0f, 0.0f, 0.0f, 0.0f,
            45.0f, 0.0f, 0.0f, 0.0f, 0.0f
        );

        float[] clip = transform(m, 0.0f, 0.0f, 0.9f, 1.0f);
        float prevNdcX = clip[0] / clip[3];
        assertTrue(prevNdcX > 0.0f, "Turning right means object was to the RIGHT (+X) in previous frame: " + prevNdcX);
    }

    @Test
    public void testCameraPitchReprojection() {
        // Player pitches down by 5 degrees (currPitch = 15, prevPitch = 10)
        Matrix4 m = Matrix4.computeClipToPrevClip(
            70.0f, 1.777f, 0.05f, 1000.0f,
            0.0f, 15.0f, 0.0f, 0.0f, 0.0f,
            0.0f, 10.0f, 0.0f, 0.0f, 0.0f
        );

        float[] clip = transform(m, 0.0f, 0.0f, 0.9f, 1.0f);
        float prevNdcY = clip[1] / clip[3];
        assertTrue(prevNdcY < 0.0f, "Pitching down means object was LOWER (-Y) in previous frame: " + prevNdcY);
    }

    @Test
    public void testForwardTranslationExpandsAndWestStrafeReprojectsCleanly() {
        // Player facing South (yaw=0, +Z) walks forward (+Z) -> point ahead in upper-right quadrant (0.4, 0.4) was closer to center in previous frame
        Matrix4 mForward = Matrix4.computeClipToPrevClip(
            70.0f, 1.777f, 0.05f, 1000.0f,
            0.0f, 0.0f, 0.0f, 0.0f, 1.0f,
            0.0f, 0.0f, 0.0f, 0.0f, 0.0f
        );
        float[] clipFwd = transform(mForward, 0.4f, 0.4f, 0.98f, 1.0f);
        float prevNdcX = clipFwd[0] / clipFwd[3];
        float prevNdcY = clipFwd[1] / clipFwd[3];
        assertTrue(prevNdcX > 0.0f && prevNdcX < 0.4f, "Walking forward shifts previous NDC inward toward center X: " + prevNdcX);
        assertTrue(prevNdcY > 0.0f && prevNdcY < 0.4f, "Walking forward shifts previous NDC inward toward center Y: " + prevNdcY);

        // Player facing South (yaw=0) strafes Right (-X in Minecraft world space):
        // stationary object at screen center (0, 0) was previously to the RIGHT (+X NDC)
        Matrix4 mStrafeRight = Matrix4.computeClipToPrevClip(
            70.0f, 1.777f, 0.05f, 1000.0f,
            0.0f, 0.0f, -0.5f, 0.0f, 0.0f,
            0.0f, 0.0f, 0.0f, 0.0f, 0.0f
        );
        float[] clipStrafe = transform(mStrafeRight, 0.0f, 0.0f, 0.95f, 1.0f);
        float strafePrevX = clipStrafe[0] / clipStrafe[3];
        assertTrue(strafePrevX > 0.0f, "Strafing right (-X) means center object was previously to the right (+X NDC): " + strafePrevX);
    }

    private static float[] transform(Matrix4 mat, float x, float y, float z, float w) {
        float[] res = new float[4];
        for (int r = 0; r < 4; r++) {
            res[r] = mat.m[0 * 4 + r] * x +
                     mat.m[1 * 4 + r] * y +
                     mat.m[2 * 4 + r] * z +
                     mat.m[3 * 4 + r] * w;
        }
        return res;
    }
}
