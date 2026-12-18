/*
 * This file is part of Baritone.
 *
 * Baritone is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Baritone is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with Baritone.  If not, see <https://www.gnu.org/licenses/>.
 */

package macaloton.freecam;

import net.minecraft.util.Mth;
import net.minecraft.world.level.material.FogType;

/**
 * Pure read-only client-side Freecam state and movement/smoothing controller.
 * Never mutates LocalPlayer position/rotations or sends network packets.
 */
public final class FreecamController {

    public static final double MIN_SPEED = 0.05;
    public static final double MAX_SPEED = 5.0;
    private static final double SCROLL_STEP_FACTOR = 1.15;

    private static final FreecamController INSTANCE = new FreecamController();

    public record MoveVec(double dx, double dy, double dz) {
    }

    private volatile boolean active = false;

    private double targetX;
    private double targetY;
    private double targetZ;
    private float targetYaw;
    private float targetPitch;

    private double x;
    private double y;
    private double z;
    private float yaw;
    private float pitch;

    private double prevX;
    private double prevY;
    private double prevZ;
    private float prevYaw;
    private float prevPitch;

    private double speed = 0.75;

    private boolean inputForward;
    private boolean inputBackward;
    private boolean inputLeft;
    private boolean inputRight;
    private boolean inputUp;
    private boolean inputDown;

    private int lastObservedHurtTime = 0;
    private String lastObservedDimension = "";

    private FreecamController() {
    }

    public static FreecamController get() {
        return INSTANCE;
    }

    public static FreecamController createForTest() {
        return new FreecamController();
    }

    public boolean isActive() {
        return this.active;
    }

    public double getSpeed() {
        return this.speed;
    }

    public void enable(double startX, double startY, double startZ, float startYaw, float startPitch, double initialSpeed, int currentHurtTime) {
        enable(startX, startY, startZ, startYaw, startPitch, initialSpeed, currentHurtTime, "");
    }

    public void enable(double startX, double startY, double startZ, float startYaw, float startPitch, double initialSpeed, int currentHurtTime, String dimensionKey) {
        this.targetX = startX;
        this.targetY = startY;
        this.targetZ = startZ;
        this.x = startX;
        this.y = startY;
        this.z = startZ;
        this.prevX = startX;
        this.prevY = startY;
        this.prevZ = startZ;

        float clampedPitch = clampPitch(startPitch);
        this.targetYaw = startYaw;
        this.targetPitch = clampedPitch;
        this.yaw = startYaw;
        this.pitch = clampedPitch;
        this.prevYaw = startYaw;
        this.prevPitch = clampedPitch;

        this.speed = clampSpeed(initialSpeed);
        this.lastObservedHurtTime = currentHurtTime;
        this.lastObservedDimension = dimensionKey == null ? "" : dimensionKey;
        clearInputs();
        this.active = true;
    }

    public void disable() {
        this.active = false;
        clearInputs();
    }

    public void clearInputs() {
        this.inputForward = false;
        this.inputBackward = false;
        this.inputLeft = false;
        this.inputRight = false;
        this.inputUp = false;
        this.inputDown = false;
    }

    public void captureInputs(boolean forward, boolean backward, boolean left, boolean right, boolean up, boolean down) {
        this.inputForward = forward;
        this.inputBackward = backward;
        this.inputLeft = left;
        this.inputRight = right;
        this.inputUp = up;
        this.inputDown = down;
    }

    public void onMouseLook(double deltaYaw, double deltaPitch) {
        if (!this.active) {
            return;
        }
        this.targetYaw = (float) (this.targetYaw + deltaYaw);
        this.targetPitch = clampPitch((float) (this.targetPitch + deltaPitch));
    }

    public double onMouseScroll(double verticalDelta) {
        if (!this.active || verticalDelta == 0.0) {
            return this.speed;
        }
        double factor = verticalDelta > 0.0 ? SCROLL_STEP_FACTOR : (1.0 / SCROLL_STEP_FACTOR);
        this.speed = clampSpeed(this.speed * factor);
        return this.speed;
    }

    public void setSpeed(double newSpeed) {
        this.speed = clampSpeed(newSpeed);
    }

    public void tick(double smoothFactor, boolean guiOpen) {
        if (!this.active) {
            return;
        }
        this.prevX = this.x;
        this.prevY = this.y;
        this.prevZ = this.z;
        this.prevYaw = this.yaw;
        this.prevPitch = this.pitch;

        if (guiOpen) {
            clearInputs();
        } else {
            MoveVec move = computeMoveVector(
                    this.inputForward,
                    this.inputBackward,
                    this.inputLeft,
                    this.inputRight,
                    this.inputUp,
                    this.inputDown,
                    this.targetYaw,
                    this.targetPitch
            );
            this.targetX += move.dx() * this.speed;
            this.targetY += move.dy() * this.speed;
            this.targetZ += move.dz() * this.speed;
        }

        double alpha = clampSmoothFactor(smoothFactor);
        this.x = Mth.lerp(alpha, this.x, this.targetX);
        this.y = Mth.lerp(alpha, this.y, this.targetY);
        this.z = Mth.lerp(alpha, this.z, this.targetZ);

        float yawDiff = Mth.wrapDegrees(this.targetYaw - this.yaw);
        this.yaw = this.yaw + yawDiff * (float) alpha;
        this.pitch = clampPitch((float) Mth.lerp(alpha, this.pitch, this.targetPitch));
    }

    public boolean checkAutoDisable(
            boolean hasPlayer,
            boolean hasLevel,
            boolean isDeadOrDying,
            boolean disableOnDamage,
            int currentHurtTime
    ) {
        return checkAutoDisable(hasPlayer, hasLevel, isDeadOrDying, disableOnDamage, currentHurtTime, this.lastObservedDimension);
    }

    public boolean checkAutoDisable(
            boolean hasPlayer,
            boolean hasLevel,
            boolean isDeadOrDying,
            boolean disableOnDamage,
            int currentHurtTime,
            String currentDimension
    ) {
        if (!this.active) {
            return false;
        }
        String dim = currentDimension == null ? "" : currentDimension;
        if (shouldAutoDisable(hasPlayer, hasLevel, isDeadOrDying, disableOnDamage, currentHurtTime, this.lastObservedHurtTime, dim, this.lastObservedDimension)) {
            disable();
            return true;
        }
        this.lastObservedHurtTime = currentHurtTime;
        this.lastObservedDimension = dim;
        return false;
    }

    public static boolean shouldAutoDisable(
            boolean hasPlayer,
            boolean hasLevel,
            boolean isDeadOrDying,
            boolean disableOnDamage,
            int currentHurtTime,
            int previousHurtTime
    ) {
        return shouldAutoDisable(hasPlayer, hasLevel, isDeadOrDying, disableOnDamage, currentHurtTime, previousHurtTime, "", "");
    }

    public static boolean shouldAutoDisable(
            boolean hasPlayer,
            boolean hasLevel,
            boolean isDeadOrDying,
            boolean disableOnDamage,
            int currentHurtTime,
            int previousHurtTime,
            String currentDimension,
            String previousDimension
    ) {
        if (!hasPlayer || !hasLevel || isDeadOrDying) {
            return true;
        }
        if (previousDimension != null && !previousDimension.isEmpty() && !previousDimension.equals(currentDimension)) {
            return true;
        }
        return disableOnDamage && currentHurtTime > 0 && currentHurtTime > previousHurtTime;
    }

    /**
     * Computes normalized camera-relative movement vector in Minecraft coordinates
     * (yaw=0 faces +Z, yaw=90 faces -X).
     */
    public static MoveVec computeMoveVector(
            boolean forward,
            boolean backward,
            boolean left,
            boolean right,
            boolean up,
            boolean down,
            float yawDeg,
            float pitchDeg
    ) {
        double fwd = (forward ? 1.0 : 0.0) - (backward ? 1.0 : 0.0);
        double strafe = (left ? 1.0 : 0.0) - (right ? 1.0 : 0.0);
        double vert = (up ? 1.0 : 0.0) - (down ? 1.0 : 0.0);

        double yawRad = Math.toRadians(yawDeg);
        double pitchRad = Math.toRadians(pitchDeg);

        double lookX = -Math.sin(yawRad) * Math.cos(pitchRad);
        double lookY = -Math.sin(pitchRad);
        double lookZ = Math.cos(yawRad) * Math.cos(pitchRad);

        // Left vector in XZ plane: (cos(yaw), 0, sin(yaw))
        double leftX = Math.cos(yawRad);
        double leftZ = Math.sin(yawRad);

        double dx = lookX * fwd + leftX * strafe;
        double dy = lookY * fwd + vert;
        double dz = lookZ * fwd + leftZ * strafe;

        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len > 1e-6) {
            dx /= len;
            dy /= len;
            dz /= len;
        }
        return new MoveVec(dx, dy, dz);
    }

    public double getInterpolatedX(float partialTicks) {
        return Mth.lerp(partialTicks, this.prevX, this.x);
    }

    public double getInterpolatedY(float partialTicks) {
        return Mth.lerp(partialTicks, this.prevY, this.y);
    }

    public double getInterpolatedZ(float partialTicks) {
        return Mth.lerp(partialTicks, this.prevZ, this.z);
    }

    public float getInterpolatedYaw(float partialTicks) {
        return Mth.rotLerp(partialTicks, this.prevYaw, this.yaw);
    }

    public float getInterpolatedPitch(float partialTicks) {
        return Mth.lerp(partialTicks, this.prevPitch, this.pitch);
    }

    public double getX() {
        return this.x;
    }

    public double getY() {
        return this.y;
    }

    public double getZ() {
        return this.z;
    }

    public float getYaw() {
        return this.yaw;
    }

    public float getPitch() {
        return this.pitch;
    }

    private static float clampPitch(float pitch) {
        return Math.max(-90.0f, Math.min(90.0f, pitch));
    }

    public static double clampSpeed(double speed) {
        if (Double.isNaN(speed) || Double.isInfinite(speed)) {
            return 0.75;
        }
        return Math.max(MIN_SPEED, Math.min(MAX_SPEED, speed));
    }

    public static double clampSmoothFactor(double smoothFactor) {
        if (Double.isNaN(smoothFactor) || Double.isInfinite(smoothFactor)) {
            return 0.25;
        }
        return Math.max(0.05, Math.min(1.0, smoothFactor));
    }

    /**
     * Resolves the camera {@link FogType} for {@code FogRenderer#getFogType}.
     * Never returns {@link FogType#NONE} because MC 26.2 {@code FogRenderer#computeFogColor}
     * throws {@code IllegalStateException: No color source environment found} for {@code NONE}.
     */
    public static FogType resolveCameraFogType(FogType original, boolean freecamActive, boolean hideSubmersionFog) {
        if (freecamActive && hideSubmersionFog) {
            return FogType.ATMOSPHERIC;
        }
        return original == FogType.NONE ? FogType.ATMOSPHERIC : original;
    }
}
