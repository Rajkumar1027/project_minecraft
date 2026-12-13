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

package macaloton.gui;

/**
 * Discrete high-level operational states displayed on Macaloton's HUD badge and GUI.
 */
public enum MacalotonBotState {
    IDLE(0xFF94A3B8),
    MINING(0xFF38BDF8),
    DELIVERING(0xFF34D399),
    BUILDING(0xFFFBBF24),
    SURVIVAL(0xFFF87171),
    RECOVERY(0xFFFB923C),
    MAINTENANCE(0xFFA78BFA),
    ORDERS(0xFF2DD4BF),
    BREATH(0xFF60A5FA);

    private final int argbAccent;

    MacalotonBotState(int argbAccent) {
        this.argbAccent = argbAccent;
    }

    public int getArgbAccent() {
        return argbAccent;
    }
}
