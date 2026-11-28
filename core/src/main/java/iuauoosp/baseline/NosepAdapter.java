// SPDX-License-Identifier: MIT
package iuauoosp.baseline;

import iuauoosp.model.Constraints;

import java.nio.file.Path;

/**
 * Adapter for NOSEP, the non-overlapping sequential pattern miner of the same
 * line, published as {@code HANP-Miner/Python/NOSEP.py}.
 *
 * <p>Group 3 of the baseline plan: the support baseline. It mines patterns whose
 * non-overlapping <em>support</em> reaches a threshold, with no utility at all —
 * confirmed in the source, where the level-one filter compares the occurrence
 * count directly rather than consulting a utility table. Its search parameter is
 * therefore a support count, not an average utility, and it is on yet another
 * scale from both this project and HANP-Miner.
 *
 * <p>Because it has no utility table, it needs none of the source patching that
 * {@link HanpMinerAdapter} performs. It runs on the upstream file unmodified,
 * which also makes it the cheapest sanity check that the shared driver and
 * parser are right: anything that breaks here is the harness, not the patch.
 *
 * <p>What it is for: showing that ranking by average utility does not reproduce
 * ranking by support. If the two top-k sets largely agree, the new measure adds
 * little, and that is a result the experiments must be able to report rather than
 * a possibility to be assumed away.
 */
public final class NosepAdapter extends NettreePythonAdapter {

    public NosepAdapter(Path moduleDirectory, String datasetName, Constraints constraints) {
        super(moduleDirectory, datasetName, constraints);
    }

    @Override
    public String name() {
        return "NOSEP";
    }

    @Override
    protected String moduleFileName() {
        return "NOSEP.py";
    }

    @Override
    protected String entryPointName() {
        return "NOSEP";
    }

    /**
     * {@code deal_range} reads these from module scope, while {@code NOSEP(...)}
     * takes them as local parameters and never publishes them. Running the file
     * as a script works only because its {@code __main__} binds the names first.
     * See {@link NettreePythonAdapter#moduleGlobals()}.
     */
    @Override
    protected java.util.Map<String, String> moduleGlobals() {
        return new java.util.LinkedHashMap<>(java.util.Map.of(
                "mingap", Integer.toString(constraints.gapMin()),
                "maxgap", Integer.toString(constraints.gapMax())));
    }
}
