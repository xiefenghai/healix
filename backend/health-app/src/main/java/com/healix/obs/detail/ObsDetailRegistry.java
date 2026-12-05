package com.healix.obs.detail;

import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * detailId → 载荷登记表（C1）。
 *
 * <p>生命周期：{@code register(PENDING)} → 入队成功 {@code markAccepted} → {@code take} 交 Sink；
 * 入队拒绝 {@code clear}；入队后放弃写库 {@code abandon}。均按<strong>本次 detailId</strong>，
 * 禁止按 traceId 盲目清理。
 *
 * <p>{@code clear} 幂等；{@code ACCEPTED} 后 {@code clear} 禁止。{@code take} 与 {@code clear}/{@code abandon}
 * 竞争时返回 empty，调用方不得伪造 WRITTEN。终态 tombstone 禁止迟到成功明细复活。
 *
 * <p>本登记表<strong>不</strong>表达 Writer 结果：无 SUCCESS / WRITE_UNCERTAIN 状态
 * （不确定写入属 3-B.7 / D16，不得在此误判为成功或普通丢弃）。
 */
public final class ObsDetailRegistry {

    public enum Phase {
        PENDING,
        ACCEPTED,
        /** clear / take / abandon 后的 tombstone，禁止复活。 */
        TERMINAL
    }

    public enum RegisterOutcome {
        REGISTERED,
        /** 已终态 tombstone，拒绝复活。 */
        REJECTED_TERMINAL,
        /** 已 ACCEPTED，拒绝覆盖。 */
        REJECTED_ACCEPTED
    }

    public enum ClearOutcome {
        CLEARED,
        IDEMPOTENT,
        /** ACCEPTED 后禁止 clear（C1）。 */
        FORBIDDEN_ACCEPTED
    }

    private final ConcurrentMap<String, Slot> slots = new ConcurrentHashMap<>();

    public RegisterOutcome register(ObsDetailPayload payload) {
        Objects.requireNonNull(payload, "payload");
        String detailId = payload.detailId();
        RegisterOutcome[] out = new RegisterOutcome[1];
        slots.compute(detailId, (id, cur) -> {
            if (cur != null && cur.phase == Phase.TERMINAL) {
                out[0] = RegisterOutcome.REJECTED_TERMINAL;
                return cur;
            }
            if (cur != null && cur.phase == Phase.ACCEPTED) {
                out[0] = RegisterOutcome.REJECTED_ACCEPTED;
                return cur;
            }
            out[0] = RegisterOutcome.REGISTERED;
            return Slot.pending(payload);
        });
        return out[0];
    }

    /**
     * 入队 ACCEPTED 后调用：PENDING → ACCEPTED。已 ACCEPTED 幂等成功；终态/缺失失败。
     */
    public boolean markAccepted(String detailId) {
        requireDetailId(detailId);
        boolean[] ok = new boolean[1];
        slots.computeIfPresent(detailId, (id, cur) -> {
            if (cur.phase == Phase.PENDING) {
                ok[0] = true;
                return Slot.accepted(cur.payload);
            }
            if (cur.phase == Phase.ACCEPTED) {
                ok[0] = true;
                return cur;
            }
            ok[0] = false;
            return cur;
        });
        return ok[0];
    }

    /**
     * 仅清理 PENDING。ACCEPTED 禁止；TERMINAL/缺失幂等。
     */
    public ClearOutcome clear(String detailId) {
        requireDetailId(detailId);
        ClearOutcome[] out = new ClearOutcome[1];
        slots.compute(detailId, (id, cur) -> {
            if (cur == null) {
                out[0] = ClearOutcome.IDEMPOTENT;
                return Slot.terminal();
            }
            if (cur.phase == Phase.TERMINAL) {
                out[0] = ClearOutcome.IDEMPOTENT;
                return cur;
            }
            if (cur.phase == Phase.ACCEPTED) {
                out[0] = ClearOutcome.FORBIDDEN_ACCEPTED;
                return cur;
            }
            out[0] = ClearOutcome.CLEARED;
            return Slot.terminal();
        });
        return out[0];
    }

    /**
     * 取出载荷供写入。PENDING/ACCEPTED → TERMINAL；与 clear/abandon 竞争则 empty（不得伪造 WRITTEN）。
     */
    public Optional<ObsDetailPayload> take(String detailId) {
        requireDetailId(detailId);
        ObsDetailPayload[] taken = new ObsDetailPayload[1];
        slots.computeIfPresent(detailId, (id, cur) -> {
            if (cur.phase == Phase.TERMINAL || cur.payload == null) {
                return cur;
            }
            taken[0] = cur.payload;
            return Slot.terminal();
        });
        return Optional.ofNullable(taken[0]);
    }

    /**
     * 入队后放弃写库（staging 丢弃 / shutdown / sink 关闭等）。
     * 释放 PENDING/ACCEPTED 载荷并落 tombstone；不表示 WRITTEN，也不表示 WRITE_UNCERTAIN。
     */
    public void abandon(String detailId) {
        requireDetailId(detailId);
        slots.computeIfPresent(detailId, (id, cur) -> {
            if (cur.phase == Phase.TERMINAL) {
                return cur;
            }
            return Slot.terminal();
        });
    }

    public Optional<ObsDetailPayload> peek(String detailId) {
        requireDetailId(detailId);
        Slot cur = slots.get(detailId);
        if (cur == null || cur.phase == Phase.TERMINAL || cur.payload == null) {
            return Optional.empty();
        }
        return Optional.of(cur.payload);
    }

    public Optional<Phase> phase(String detailId) {
        requireDetailId(detailId);
        Slot cur = slots.get(detailId);
        return cur == null ? Optional.empty() : Optional.of(cur.phase);
    }

    public boolean isTerminal(String detailId) {
        return phase(detailId).orElse(null) == Phase.TERMINAL;
    }

    /** 仍持有载荷的槽位数（PENDING + ACCEPTED）。 */
    public int size() {
        int n = 0;
        for (Slot s : slots.values()) {
            if (s.phase == Phase.PENDING || s.phase == Phase.ACCEPTED) {
                n++;
            }
        }
        return n;
    }

    /** 含 tombstone 的槽位总数（测试用）。 */
    public int slotCount() {
        return slots.size();
    }

    private static void requireDetailId(String detailId) {
        if (detailId == null || detailId.isBlank()) {
            throw new IllegalArgumentException("detailId required");
        }
    }

    private static final class Slot {
        private final Phase phase;
        private final ObsDetailPayload payload;

        private Slot(Phase phase, ObsDetailPayload payload) {
            this.phase = phase;
            this.payload = payload;
        }

        static Slot pending(ObsDetailPayload payload) {
            return new Slot(Phase.PENDING, Objects.requireNonNull(payload));
        }

        static Slot accepted(ObsDetailPayload payload) {
            return new Slot(Phase.ACCEPTED, Objects.requireNonNull(payload));
        }

        static Slot terminal() {
            return new Slot(Phase.TERMINAL, null);
        }
    }
}
