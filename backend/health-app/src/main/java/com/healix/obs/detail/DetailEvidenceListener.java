package com.healix.obs.detail;

import java.util.List;

/** Writer / Sink 逐条 Evidence 回调（C2）。一批可跨多 Trace。 */
@FunctionalInterface
public interface DetailEvidenceListener {

    void onDetailWriteResults(List<DetailWriteResult> results);

    DetailEvidenceListener NOOP = results -> {
    };
}
