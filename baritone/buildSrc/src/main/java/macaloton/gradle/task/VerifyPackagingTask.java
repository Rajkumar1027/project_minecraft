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

package macaloton.gradle.task;

import macaloton.gradle.util.PackagingVerifier;
import org.gradle.api.GradleException;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.TaskAction;

import java.nio.file.Path;

/**
 * Verifies the generated API, standalone, and unoptimized distribution JARs and checksums.txt.
 */
public class VerifyPackagingTask extends MacalotonGradleTask {

    @Input
    private String expectedBuildId;

    public String getExpectedBuildId() {
        return expectedBuildId;
    }

    public void setExpectedBuildId(String expectedBuildId) {
        this.expectedBuildId = expectedBuildId;
    }

    @TaskAction
    protected void exec() throws Exception {
        super.doFirst();

        Path api = getRootRelativeFile("dist/" + this.artifactApiPath.getFileName());
        Path standalone = getRootRelativeFile("dist/" + this.artifactStandalonePath.getFileName());
        Path unoptimized = getRootRelativeFile("dist/" + this.artifactUnoptimizedPath.getFileName());
        Path checksums = getRootRelativeFile("dist/checksums.txt");
        String version = getProject().getVersion().toString();

        try {
            PackagingVerifier.verifyDist(api, standalone, unoptimized, checksums, version, this.expectedBuildId);
        } catch (RuntimeException e) {
            throw new GradleException(e.getMessage(), e);
        }

        System.out.println("Verified Macaloton packaging (standalone & unoptimized JARs, mixins, manifest, debug attributes, checksums).");
    }
}
