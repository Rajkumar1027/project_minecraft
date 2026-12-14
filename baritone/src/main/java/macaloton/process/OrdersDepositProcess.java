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

package macaloton.process;

import macaloton.Macaloton;
import macaloton.MacalotonRuntime;
import macaloton.api.process.PathingCommand;
import macaloton.api.process.PathingCommandType;
import macaloton.orders.OrdersNavigator;
import macaloton.utils.MacalotonProcessHelper;
import net.minecraft.client.Minecraft;

/**
 * Temporary high-priority process that pauses active gathering tasks during /orders deposits
 * and restores control cleanly once the deposit completes or aborts.
 */
public final class OrdersDepositProcess extends MacalotonProcessHelper {

    public OrdersDepositProcess(Macaloton macaloton) {
        super(macaloton);
    }

    @Override
    public boolean isActive() {
        if (ctx.player() == null || ctx.world() == null) {
            return false;
        }
        MacalotonRuntime runtime = macaloton.getMacalotonRuntime();
        if (runtime == null || runtime.getOrdersNavigator() == null) {
            return false;
        }
        OrdersNavigator nav = runtime.getOrdersNavigator();
        boolean gatheringActive = macaloton.getMineProcess().isActive() || macaloton.getFarmProcess().isActive();
        return nav.shouldTriggerAutomatically(Minecraft.getInstance(), macaloton, runtime, gatheringActive);
    }

    @Override
    public PathingCommand onTick(boolean calcFailed, boolean isSafeToCancel) {
        return new PathingCommand(null, PathingCommandType.REQUEST_PAUSE);
    }

    @Override
    public void onLostControl() {
    }

    @Override
    public String displayName0() {
        return "orders deposit";
    }

    @Override
    public double priority() {
        return 4.8;
    }

    @Override
    public boolean isTemporary() {
        return true;
    }
}
