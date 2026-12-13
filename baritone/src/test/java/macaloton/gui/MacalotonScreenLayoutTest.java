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

import org.junit.Test;

import static org.junit.Assert.assertTrue;

public class MacalotonScreenLayoutTest {

    @Test
    public void keepsPanelFooterStatusAndAllTabsInsideCompactViewports() {
        int[][] viewports = {
                {480, 240},
                {480, 250},
                {480, 270},
                {320, 240},
                {854, 480}
        };

        for (int[] vp : viewports) {
            int w = vp[0];
            int h = vp[1];
            MacalotonScreen.LayoutMetrics m = MacalotonScreen.computeLayout(w, h);

            assertTrue("panelLeft >= 0 for " + w + "x" + h, m.panelLeft() >= 0);
            assertTrue("panelTop >= 0 for " + w + "x" + h, m.panelTop() >= 0);
            assertTrue("panel right within screenWidth for " + w + "x" + h, m.panelLeft() + m.panelWidth() <= w);
            assertTrue("panelBottom <= screenHeight for " + w + "x" + h, m.panelBottom() <= h);

            // Header -> Tabs -> Body -> Status -> Footer ordered without overlap
            assertTrue("title inside panel", m.titleY() >= m.panelTop() && m.titleY() + 9 < m.tabY());
            assertTrue("tabs above body", m.tabY() + m.tabHeight() <= m.bodyTop());
            assertTrue("body above status", m.bodyBottom() <= m.statusY());
            assertTrue("status above footer", m.statusY() + 9 <= m.footerY());
            assertTrue("footer strictly inside panelBottom", m.footerBottom() <= m.panelBottom() - 4);
            assertTrue("footer strictly within screenHeight", m.footerBottom() <= h);

            // General tab content (toggle rows + token budget + first stat line) fits inside body
            assertTrue("token budget input fits inside bodyBottom", m.bodyTop() + 82 <= m.bodyBottom());

            // Paginated lists + pagination controls stay strictly inside bodyBottom
            assertTrue("page controls top >= bodyTop", m.pageControlsY() >= m.bodyTop());
            assertTrue("page controls bottom <= bodyBottom", m.pageControlsY() + 18 <= m.bodyBottom());
            assertTrue("at least 1 owner row per page", m.ownersPerPage() >= 1);
            assertTrue("at least 1 secret row per page", m.secretsPerPage() >= 1);
            assertTrue("at least 1 order target row per page", m.targetsPerPage() >= 1);
            assertTrue("owner rows stop above page controls", m.bodyTop() + 34 + (m.ownersPerPage() * 20) <= m.pageControlsY());
            assertTrue("secret rows stop above page controls", m.bodyTop() + 14 + (m.secretsPerPage() * 23) <= m.pageControlsY());
            assertTrue("order target rows stop above page controls", m.bodyTop() + 76 + (m.targetsPerPage() * 20) <= m.pageControlsY());
        }
    }
}
