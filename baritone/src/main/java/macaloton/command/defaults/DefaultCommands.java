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

import macaloton.api.IMacaloton;
import macaloton.api.command.ICommand;

import java.util.*;

public final class DefaultCommands {

    private DefaultCommands() {
    }

    public static List<ICommand> createAll(IMacaloton macaloton) {
        Objects.requireNonNull(macaloton);
        List<ICommand> commands = new ArrayList<>(Arrays.asList(
                new HelpCommand(macaloton),
                new SetCommand(macaloton),
                new CommandAlias(macaloton, Arrays.asList("modified", "mod", "modifiedsettings"), "List modified settings", "set modified"),
                new CommandAlias(macaloton, "reset", "Reset all settings or just one", "set reset"),
                new GoalCommand(macaloton),
                new GotoCommand(macaloton),
                new PathCommand(macaloton),
                new ProcCommand(macaloton),
                new ETACommand(macaloton),
                new VersionCommand(macaloton),
                new RepackCommand(macaloton),
                new BuildCommand(macaloton),
                //new SchematicaCommand(macaloton),
                new LitematicaCommand(macaloton),
                new ComeCommand(macaloton),
                new AxisCommand(macaloton),
                new ForceCancelCommand(macaloton),
                new GcCommand(macaloton),
                new InvertCommand(macaloton),
                new TunnelCommand(macaloton),
                new RenderCommand(macaloton),
                new FarmCommand(macaloton),
                new FollowCommand(macaloton),
                new PickupCommand(macaloton),
                new ExploreFilterCommand(macaloton),
                new ReloadAllCommand(macaloton),
                new SaveAllCommand(macaloton),
                new ExploreCommand(macaloton),
                new BlacklistCommand(macaloton),
                new FindCommand(macaloton),
                new MineCommand(macaloton),
                new ClickCommand(macaloton),
                new SurfaceCommand(macaloton),
                new ThisWayCommand(macaloton),
                new WaypointsCommand(macaloton),
                new CommandAlias(macaloton, "sethome", "Sets your home waypoint", "waypoints save home"),
                new CommandAlias(macaloton, "home", "Path to your home waypoint", "waypoints goto home"),
                new SelCommand(macaloton),
                new ElytraCommand(macaloton),
                new MacalotonCommand(macaloton)
        ));
        ExecutionControlCommands prc = new ExecutionControlCommands(macaloton);
        commands.add(prc.pauseCommand);
        commands.add(prc.resumeCommand);
        commands.add(prc.pausedCommand);
        commands.add(prc.cancelCommand);
        return Collections.unmodifiableList(commands);
    }
}
