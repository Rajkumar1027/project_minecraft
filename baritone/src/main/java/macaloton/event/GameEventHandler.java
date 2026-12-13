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

package macaloton.event;

import macaloton.Macaloton;
import macaloton.api.event.events.*;
import macaloton.api.event.events.type.EventState;
import macaloton.api.event.listener.IEventBus;
import macaloton.api.event.listener.IGameEventListener;
import macaloton.api.utils.Helper;
import macaloton.api.utils.Pair;
import macaloton.cache.CachedChunk;
import macaloton.cache.WorldProvider;
import macaloton.safety.HookCircuitBreaker;
import macaloton.utils.BlockStateInterface;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * @author Brady
 * @since 7/31/2018
 */
public final class GameEventHandler implements IEventBus, Helper {

    private final Macaloton macaloton;

    private final List<IGameEventListener> listeners = new CopyOnWriteArrayList<>();

    public GameEventHandler(Macaloton macaloton) {
        this.macaloton = macaloton;
    }

    private void dispatch(Consumer<IGameEventListener> action) {
        if (HookCircuitBreaker.global().isDisabled("GameEventHandler")) {
            return;
        }
        for (IGameEventListener listener : this.listeners) {
            HookCircuitBreaker.global().runGuarded("GameEventHandler", () -> action.accept(listener));
        }
    }

    @Override
    public final void onTick(TickEvent event) {
        if (event != null && event.getType() == TickEvent.Type.IN) {
            try {
                macaloton.bsi = new BlockStateInterface(macaloton.getPlayerContext(), true);
            } catch (Throwable ex) {
                HookCircuitBreaker.global().recordFailure("GameEventHandler.bsi", ex);
                macaloton.bsi = null;
            }
        } else {
            macaloton.bsi = null;
        }
        dispatch(l -> l.onTick(event));
    }

    @Override
    public void onPostTick(TickEvent event) {
        dispatch(l -> l.onPostTick(event));
    }

    @Override
    public final void onPlayerUpdate(PlayerUpdateEvent event) {
        dispatch(l -> l.onPlayerUpdate(event));
    }

    @Override
    public final void onSendChatMessage(ChatEvent event) {
        dispatch(l -> l.onSendChatMessage(event));
    }

    @Override
    public void onPreTabComplete(TabCompleteEvent event) {
        dispatch(l -> l.onPreTabComplete(event));
    }

    @Override
    public void onChunkEvent(ChunkEvent event) {
        if (event == null) {
            return;
        }
        EventState state = event.getState();
        ChunkEvent.Type type = event.getType();

        Level world = macaloton.getPlayerContext().world();
        if (world != null) {
            // Whenever the server sends us to another dimension, chunks are unloaded
            // technically after the new world has been loaded, so we perform a check
            // to make sure the chunk being unloaded is already loaded.
            boolean isPreUnload = state == EventState.PRE
                    && type == ChunkEvent.Type.UNLOAD
                    && world.getChunkSource().getChunk(event.getX(), event.getZ(), null, false) != null;

            if (event.isPostPopulate() || isPreUnload) {
                macaloton.getWorldProvider().ifWorldLoaded(worldData -> {
                    LevelChunk chunk = world.getChunk(event.getX(), event.getZ());
                    worldData.getCachedWorld().queueForPacking(chunk);
                });
            }
        }

        dispatch(l -> l.onChunkEvent(event));
    }

    @Override
    public void onBlockChange(BlockChangeEvent event) {
        if (event == null) {
            return;
        }
        if (Macaloton.settings().repackOnAnyBlockChange.value) {
            final boolean keepingTrackOf = event.getBlocks().stream()
                    .map(Pair::second).map(BlockState::getBlock)
                    .anyMatch(CachedChunk.BLOCKS_TO_KEEP_TRACK_OF::contains);

            if (keepingTrackOf) {
                macaloton.getWorldProvider().ifWorldLoaded(worldData -> {
                    final Level world = macaloton.getPlayerContext().world();
                    if (world != null) {
                        ChunkPos pos = event.getChunkPos();
                        worldData.getCachedWorld().queueForPacking(world.getChunk(pos.x(), pos.z()));
                    }
                });
            }
        }

        dispatch(l -> l.onBlockChange(event));
    }

    @Override
    public final void onRenderPass(RenderEvent event) {
        dispatch(l -> l.onRenderPass(event));
    }

    @Override
    public final void onWorldEvent(WorldEvent event) {
        if (event == null) {
            return;
        }
        WorldProvider cache = macaloton.getWorldProvider();

        if (event.getState() == EventState.POST) {
            cache.closeWorld();
            if (event.getWorld() != null) {
                cache.initWorld(event.getWorld());
            }
        }

        dispatch(l -> l.onWorldEvent(event));
    }

    @Override
    public final void onSendPacket(PacketEvent event) {
        dispatch(l -> l.onSendPacket(event));
    }

    @Override
    public final void onReceivePacket(PacketEvent event) {
        dispatch(l -> l.onReceivePacket(event));
    }

    @Override
    public void onPlayerRotationMove(RotationMoveEvent event) {
        dispatch(l -> l.onPlayerRotationMove(event));
    }

    @Override
    public void onPlayerSprintState(SprintStateEvent event) {
        dispatch(l -> l.onPlayerSprintState(event));
    }

    @Override
    public void onBlockInteract(BlockInteractEvent event) {
        dispatch(l -> l.onBlockInteract(event));
    }

    @Override
    public void onPlayerDeath() {
        dispatch(IGameEventListener::onPlayerDeath);
    }

    @Override
    public void onPathEvent(PathEvent event) {
        dispatch(l -> l.onPathEvent(event));
    }

    @Override
    public final void registerEventListener(IGameEventListener listener) {
        this.listeners.add(listener);
    }
}
