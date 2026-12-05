package com.modeltrial.provider;

import java.util.List;
import java.util.Map;

/**
 * Capabilities a provider advertises so the UI and the evaluation engine can
 * explain what is and is not measurable for it.
 *
 * @param producesCodeChanges      whether the provider actually edits the worktree
 * @param reportsTokenUsage        whether the provider returns token counts
 * @param reportsCost              whether the provider returns a cost figure
 * @param automated                whether execution needs no human involvement
 * @param supportsLiveOutput       whether output can be streamed while running
 * @param notes                    human-readable caveats shown in the UI
 */
public record ProviderCapabilities(
        boolean producesCodeChanges,
        boolean reportsTokenUsage,
        boolean reportsCost,
        boolean automated,
        boolean supportsLiveOutput,
        List<String> notes
) {

    public ProviderCapabilities {
        notes = notes == null ? List.of() : List.copyOf(notes);
    }

    public static ProviderCapabilities manual() {
        return new ProviderCapabilities(false, false, false, false, false,
                List.of(
                        "Manual mode: you apply the change yourself, then mark the run complete.",
                        "Token usage and cost are not available for manual runs."));
    }
}
