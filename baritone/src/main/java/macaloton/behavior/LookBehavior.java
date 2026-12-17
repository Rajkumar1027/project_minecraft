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

package macaloton.behavior;

import macaloton.Macaloton;
import macaloton.api.Settings;
import macaloton.api.behavior.ILookBehavior;
import macaloton.api.behavior.look.IAimProcessor;
import macaloton.api.behavior.look.ITickableAimProcessor;
import macaloton.api.event.events.*;
import macaloton.api.event.events.type.EventState;
import macaloton.api.utils.IPlayerContext;
import macaloton.api.utils.Rotation;
import macaloton.behavior.look.ForkableRandom;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Optional;

public final class LookBehavior extends Behavior implements ILookBehavior {

    /**
     * The current look target, may be {@code null}.
     */
    private Target target;

    /**
     * The last player rotation. Used to restore the player's angle when using free look.
     *
     * @see Settings#freeLook
     */
    private Rotation prevRotation;

    private final AimProcessor processor;
    private final SmoothLookController smoothLookController;

    public LookBehavior(Macaloton macaloton) {
        super(macaloton);
        this.processor = new AimProcessor(macaloton.getPlayerContext());
        this.smoothLookController = new SmoothLookController();
    }

    @Override
    public void updateTarget(Rotation rotation, boolean blockInteract) {
        this.target = new Target(rotation, Target.Mode.resolve(ctx, blockInteract));
    }

    @Override
    public IAimProcessor getAimProcessor() {
        return this.processor;
    }

    @Override
    public void onTick(TickEvent event) {
        if (event.getType() == TickEvent.Type.IN) {
            this.processor.tick();
        }
    }

    @Override
    public void onPlayerUpdate(PlayerUpdateEvent event) {

        if (this.target == null) {
            if (event.getState() == EventState.POST) {
                this.prevRotation = null;
                this.smoothLookController.onIdlePost();
            }
            return;
        }

        switch (event.getState()) {
            case PRE: {
                if (this.target.mode == Target.Mode.NONE) {
                    // Just return for PRE, we still want to set target to null on POST
                    return;
                }

                this.prevRotation = new Rotation(ctx.player().getYRot(), ctx.player().getXRot());
                final Rotation actual = this.processor.peekRotation(this.target.rotation);
                this.smoothLookController.recordServerRotation(actual);
                ctx.player().setYRot(actual.getYaw());
                ctx.player().setXRot(actual.getPitch());
                break;
            }
            case POST: {
                // Reset the player's rotations back to their original values
                if (this.prevRotation != null) {
                    final boolean fallFlying = ctx.player().isFallFlying();
                    final boolean useSmoothLook = fallFlying
                            ? Macaloton.settings().elytraSmoothLook.value
                            : Macaloton.settings().smoothLook.value;
                    final int bufferLimit = Math.max(1, Macaloton.settings().smoothLookTicks.value);
                    Rotation visualRotation = this.smoothLookController.onTargetPost(
                            this.prevRotation,
                            this.target.rotation,
                            this.target.mode == Target.Mode.SERVER,
                            useSmoothLook,
                            fallFlying,
                            bufferLimit,
                            Macaloton.settings().smoothLookFactor.value
                    );
                    if (visualRotation != null) {
                        ctx.player().setYRot(visualRotation.getYaw());
                        ctx.player().setXRot(visualRotation.getPitch());
                    }
                    //ctx.player().xRotO = prevRotation.getPitch();
                    //ctx.player().yRotO = prevRotation.getYaw();
                    this.prevRotation = null;
                } else {
                    this.smoothLookController.clearOverrideOnly();
                }
                // The target is done being used for this game tick, so it can be invalidated
                this.target = null;
                break;
            }
            default:
                break;
        }
    }

    @Override
    public void onSendPacket(PacketEvent event) {
        if (!(event.getPacket() instanceof ServerboundMovePlayerPacket)) {
            return;
        }

        final ServerboundMovePlayerPacket packet = (ServerboundMovePlayerPacket) event.getPacket();
        if (packet instanceof ServerboundMovePlayerPacket.Rot || packet instanceof ServerboundMovePlayerPacket.PosRot) {
            this.smoothLookController.recordServerRotation(new Rotation(packet.getYRot(0.0f), packet.getXRot(0.0f)));
        }
    }

    @Override
    public void onWorldEvent(WorldEvent event) {
        this.target = null;
        this.prevRotation = null;
        this.smoothLookController.resetAll();
    }

    public void pig() {
        if (this.target != null) {
            final Rotation actual = this.processor.peekRotation(this.target.rotation);
            ctx.player().setYRot(actual.getYaw());
        }
    }

    public Optional<Rotation> getEffectiveRotation() {
        return this.smoothLookController.getEffectiveRotation(Macaloton.settings().freeLook.value);
    }

    /**
     * Tracks visual rotation smoothing and server-side effective aim so {@code smoothLook=true}
     * with {@code freeLook=false} eases the camera without lagging {@code playerRotations()} or raycasts.
     */
    static final class SmoothLookController {
        private final Deque<Float> smoothYawBuffer = new ArrayDeque<>();
        private final Deque<Float> smoothPitchBuffer = new ArrayDeque<>();
        private Rotation serverRotation;
        private boolean smoothLookOverrideActive;
        private boolean hasDampedState;
        private float dampedYaw;
        private float dampedPitch;

        void recordServerRotation(Rotation rotation) {
            this.serverRotation = rotation;
        }

        Rotation onTargetPost(
                Rotation prevRotation,
                Rotation targetRotation,
                boolean serverMode,
                boolean useSmoothLook,
                boolean fallFlying,
                int bufferLimit,
                double smoothFactor
        ) {
            int limit = Math.max(1, bufferLimit);
            if (useSmoothLook && this.smoothYawBuffer.isEmpty()) {
                for (int i = 1; i < limit; i++) {
                    this.smoothYawBuffer.addLast(prevRotation.getYaw());
                    this.smoothPitchBuffer.addLast(prevRotation.getPitch());
                }
            }
            this.smoothYawBuffer.addLast(targetRotation.getYaw());
            while (this.smoothYawBuffer.size() > limit) {
                this.smoothYawBuffer.removeFirst();
            }
            this.smoothPitchBuffer.addLast(targetRotation.getPitch());
            while (this.smoothPitchBuffer.size() > limit) {
                this.smoothPitchBuffer.removeFirst();
            }
            if (serverMode) {
                this.smoothLookOverrideActive = false;
                this.hasDampedState = false;
                return prevRotation;
            }
            if (useSmoothLook) {
                this.smoothLookOverrideActive = true;
                float avgYaw = smoothYawAverage(this.smoothYawBuffer, prevRotation.getYaw());
                float avgPitch = smoothPitchAverage(this.smoothPitchBuffer, prevRotation.getPitch());
                float alpha = (float) Math.max(0.05, Math.min(1.0, smoothFactor));
                if (!this.hasDampedState) {
                    this.dampedYaw = prevRotation.getYaw();
                    this.dampedPitch = prevRotation.getPitch();
                    this.hasDampedState = true;
                }
                this.dampedYaw = dampAngle(this.dampedYaw, avgYaw, alpha, true);
                this.dampedPitch = dampAngle(this.dampedPitch, avgPitch, alpha, false);
                return new Rotation(this.dampedYaw, this.dampedPitch);
            }
            this.smoothLookOverrideActive = false;
            this.hasDampedState = false;
            return null;
        }

        void clearOverrideOnly() {
            this.smoothLookOverrideActive = false;
        }

        void onIdlePost() {
            this.smoothLookOverrideActive = false;
            this.hasDampedState = false;
            this.smoothYawBuffer.clear();
            this.smoothPitchBuffer.clear();
        }

        void resetAll() {
            this.serverRotation = null;
            onIdlePost();
        }

        Optional<Rotation> getEffectiveRotation(boolean freeLook) {
            if (freeLook || this.smoothLookOverrideActive) {
                return Optional.ofNullable(this.serverRotation);
            }
            // If freeLook and smoothLook override aren't active, just defer to the player's actual rotations
            return Optional.empty();
        }
    }

    static float dampAngle(float current, float target, float factor, boolean wrapYaw) {
        float alpha = Math.max(0.05f, Math.min(1.0f, factor));
        float delta = wrapYaw ? Rotation.normalizeYaw(target - current) : (target - current);
        float next = current + delta * alpha;
        return wrapYaw ? Rotation.normalizeYaw(next) : Math.max(-90.0f, Math.min(90.0f, next));
    }

    static float smoothYawAverage(Deque<Float> buffer, float fallback) {
        if (buffer.isEmpty()) {
            return fallback;
        }
        float reference = buffer.peekLast();
        double sumDiff = 0.0;
        for (float angle : buffer) {
            sumDiff += Rotation.normalizeYaw(angle - reference);
        }
        return Rotation.normalizeYaw(reference + (float) (sumDiff / buffer.size()));
    }

    static float smoothPitchAverage(Deque<Float> buffer, float fallback) {
        if (buffer.isEmpty()) {
            return fallback;
        }
        return (float) buffer.stream().mapToDouble(d -> d).average().orElse(fallback);
    }

    @Override
    public void onPlayerRotationMove(RotationMoveEvent event) {
        if (this.target != null) {
            final Rotation actual = this.processor.peekRotation(this.target.rotation);
            event.setYaw(actual.getYaw());
            event.setPitch(actual.getPitch());
        }
    }

    private static final class AimProcessor extends AbstractAimProcessor {

        public AimProcessor(final IPlayerContext ctx) {
            super(ctx);
        }

        @Override
        protected Rotation getPrevRotation() {
            // Implementation will use LookBehavior.serverRotation
            return ctx.playerRotations();
        }
    }

    private static abstract class AbstractAimProcessor implements ITickableAimProcessor {

        protected final IPlayerContext ctx;
        private final ForkableRandom rand;
        private double randomYawOffset;
        private double randomPitchOffset;

        public AbstractAimProcessor(IPlayerContext ctx) {
            this.ctx = ctx;
            this.rand = new ForkableRandom();
        }

        private AbstractAimProcessor(final AbstractAimProcessor source) {
            this.ctx = source.ctx;
            this.rand = source.rand.fork();
            this.randomYawOffset = source.randomYawOffset;
            this.randomPitchOffset = source.randomPitchOffset;
        }

        @Override
        public final Rotation peekRotation(final Rotation rotation) {
            final Rotation prev = this.getPrevRotation();

            float desiredYaw = rotation.getYaw();
            float desiredPitch = rotation.getPitch();

            // In other words, the target doesn't care about the pitch, so it used playerRotations().getPitch()
            // and it's safe to adjust it to a normal level
            if (desiredPitch == prev.getPitch()) {
                desiredPitch = nudgeToLevel(desiredPitch);
            }

            desiredYaw += this.randomYawOffset;
            desiredPitch += this.randomPitchOffset;

            return new Rotation(
                    this.calculateMouseMove(prev.getYaw(), desiredYaw, true),
                    this.calculateMouseMove(prev.getPitch(), desiredPitch, false)
            ).clamp();
        }

        @Override
        public final void tick() {
            // randomLooking
            this.randomYawOffset = (this.rand.nextDouble() - 0.5) * Macaloton.settings().randomLooking.value;
            this.randomPitchOffset = (this.rand.nextDouble() - 0.5) * Macaloton.settings().randomLooking.value;

            // randomLooking113
            double random = this.rand.nextDouble() - 0.5;
            if (Math.abs(random) < 0.1) {
                random *= 4;
            }
            this.randomYawOffset += random * Macaloton.settings().randomLooking113.value;
        }

        @Override
        public final void advance(int ticks) {
            for (int i = 0; i < ticks; i++) {
                this.tick();
            }
        }

        @Override
        public Rotation nextRotation(final Rotation rotation) {
            final Rotation actual = this.peekRotation(rotation);
            this.tick();
            return actual;
        }

        @Override
        public final ITickableAimProcessor fork() {
            return new AbstractAimProcessor(this) {

                private Rotation prev = AbstractAimProcessor.this.getPrevRotation();

                @Override
                public Rotation nextRotation(final Rotation rotation) {
                    return (this.prev = super.nextRotation(rotation));
                }

                @Override
                protected Rotation getPrevRotation() {
                    return this.prev;
                }
            };
        }

        protected abstract Rotation getPrevRotation();

        /**
         * Nudges the player's pitch to a regular level. (Between {@code -20} and {@code 10}, increments are by {@code 1})
         */
        private float nudgeToLevel(float pitch) {
            if (pitch < -20) {
                return pitch + 1;
            } else if (pitch > 10) {
                return pitch - 1;
            }
            return pitch;
        }

        private float calculateMouseMove(float current, float target, boolean wrapYaw) {
            return stepMouseAngle(current, target, wrapYaw, ctx.minecraft().options.sensitivity().get());
        }
    }

    static float stepMouseAngle(float current, float target, boolean wrapYaw, double sensitivity) {
        final float delta = wrapYaw ? Rotation.normalizeYaw(target - current) : (target - current);
        final float minAngleChange = mouseToAngle(1, sensitivity);
        if (minAngleChange <= 0.0f || Math.abs(delta) < minAngleChange) {
            return current + delta;
        }
        final double deltaPx = Math.round(delta / minAngleChange); // yes, even the mouse movements use double
        return deltaPx == 0.0d ? current + delta : current + mouseToAngle(deltaPx, sensitivity);
    }

    private static float mouseToAngle(double mouseDelta, double sensitivity) {
        // casting float literals to double gets us the precise values used by mc
        final double f = sensitivity * (double) 0.6f + (double) 0.2f;
        return (float) (mouseDelta * f * f * f * 8.0d) * 0.15f; // yes, one double and one float scaling factor
    }

    private static class Target {

        public final Rotation rotation;
        public final Mode mode;

        public Target(Rotation rotation, Mode mode) {
            this.rotation = rotation;
            this.mode = mode;
        }

        enum Mode {
            /**
             * Rotation will be set client-side and is visual to the player
             */
            CLIENT,

            /**
             * Rotation will be set server-side and is silent to the player
             */
            SERVER,

            /**
             * Rotation will remain unaffected on both the client and server
             */
            NONE;

            static Mode resolve(IPlayerContext ctx, boolean blockInteract) {
                final Settings settings = Macaloton.settings();
                final boolean antiCheat = settings.antiCheatCompatibility.value;
                final boolean blockFreeLook = settings.blockFreeLook.value;

                if (ctx.player().isFallFlying()) {
                    // always need to set angles while flying
                    return settings.elytraFreeLook.value ? SERVER : CLIENT;
                } else if (settings.allowSwimming.value && ctx.player().isSwimming()) {
                    // same idea as fall flying: pitch is what actually steers you up and down while
                    // swimming, so the angles always need to be set. SERVER restores the free look camera
                    // afterwards, so the user's view stays put either way.
                    // unless we're mining: the crosshair has to actually be on the block or objectMouseOver
                    // never sees it and we swim in place clicking at the user's view forever. same rule as
                    // the freeLook branch below
                    if (blockInteract && !blockFreeLook) {
                        return CLIENT;
                    }
                    return settings.freeLook.value ? SERVER : CLIENT;
                } else if (settings.freeLook.value) {
                    // Regardless of if antiCheatCompatibility is enabled, if a blockInteract is requested then the player
                    // rotation needs to be set somehow, otherwise Macaloton will halt since objectMouseOver() will just be
                    // whatever the player is mousing over visually. Let's just settle for setting it silently.
                    if (blockInteract) {
                        return blockFreeLook ? SERVER : CLIENT;
                    }
                    return antiCheat ? SERVER : NONE;
                }

                // all freeLook settings are disabled so set the angles
                return CLIENT;
            }
        }
    }
}
