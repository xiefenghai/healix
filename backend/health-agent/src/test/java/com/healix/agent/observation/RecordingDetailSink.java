package com.healix.agent.observation;

import java.util.ArrayList;
import java.util.List;

final class RecordingDetailSink implements DetailSink {

    final List<String> inserted = new ArrayList<>();

    @Override
    public void insert(String traceId, String detailId) {
        inserted.add(traceId + ":" + detailId);
    }

    boolean inserted(String traceId, String detailId) {
        return inserted.contains(traceId + ":" + detailId);
    }
}
