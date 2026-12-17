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

package macaloton.command.defaults;

import macaloton.Macaloton;
import macaloton.api.MacalotonAPI;
import macaloton.api.IMacaloton;
import macaloton.api.command.Command;
import macaloton.api.command.argument.IArgConsumer;
import macaloton.api.command.datatypes.ForBlockOptionalMeta;
import macaloton.api.command.exception.CommandException;
import macaloton.api.utils.BlockOptionalMeta;
import macaloton.api.utils.BlockOptionalMetaLookup;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

public class MineCommand extends Command {

    public MineCommand(IMacaloton macaloton) {
        super(macaloton, "mine");
    }

    @Override
    public void execute(String label, IArgConsumer args) throws CommandException {
        int quantity = args.getAsOrDefault(Integer.class, 0);
        args.requireMin(1);
        List<BlockOptionalMeta> boms = new ArrayList<>();
        while (args.hasAny()) {
            boms.add(args.getDatatypeFor(ForBlockOptionalMeta.INSTANCE));
        }
        if (macaloton instanceof macaloton.Macaloton impl && impl.getMaintenanceProcess() != null) {
            impl.getMaintenanceProcess().clearSavedResume();
        }
        MacalotonAPI.getProvider().getWorldScanner().repack(ctx);
        if (Macaloton.settings().minePriorityMode.value && boms.size() >= 2 && boms.size() <= 3
                && macaloton.getMineProcess() instanceof macaloton.process.MineProcess mineProcess) {
            StringBuilder summary = new StringBuilder();
            for (int i = 0; i < boms.size(); i++) {
                if (i > 0) {
                    summary.append(", ");
                }
                summary.append("P").append(i + 1).append("=").append(boms.get(i).getBlock().getName().getString());
            }
            logDirect("Mining priority targets: " + summary);
            mineProcess.minePriority(quantity, boms);
        } else {
            logDirect(String.format("Mining %s", boms.toString()));
            macaloton.getMineProcess().mine(quantity, new BlockOptionalMetaLookup(boms, Macaloton.settings().mineDropsConsiderSilkTouch.value));
        }
    }

    @Override
    public Stream<String> tabComplete(String label, IArgConsumer args) throws CommandException {
        args.getAsOrDefault(Integer.class, 0);
        while (args.has(2)) {
            args.getDatatypeFor(ForBlockOptionalMeta.INSTANCE);
        }
        return args.tabCompleteDatatype(ForBlockOptionalMeta.INSTANCE);
    }

    @Override
    public String getShortDesc() {
        return "Mine some blocks";
    }

    @Override
    public List<String> getLongDesc() {
        return Arrays.asList(
                "The mine command allows you to tell Macaloton to search for and mine individual blocks.",
                "",
                "The specified blocks can be ores, or any other block.",
                "",
                "Also see the legitMine settings (see #set l legitMine).",
                "",
                "Usage:",
                "> mine <blocks...> - Mine blocks.",
                "> mine <n> <blocks...> - Mine blocks until you have n of their drops.",
                "",
                "Examples:",
                "> mine diamond_ore deepslate_diamond_ore - Mines all diamonds it can find.",
                "> mine 64 diamond_ore - Mines diamond ore until you have 5 diamonds."
        );
    }
}
