package com.sequenceiq.freeipa.service.freeipa.cleanup;

import java.util.Objects;
import java.util.Set;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * What one keep-alive entry cleanup does: which removed hosts' entries it deletes, which surviving server deletes them, which surviving
 * servers run the state and the time after which no delete may be started. It is computed once and kept in the flow log, so a flow that is
 * restarted on another node (e.g. after a pod restart) runs the same cleanup again, with the same deleter and the same cutoff, instead of a
 * new one: a second deleter or a later cutoff could add a second delete CSN or a delete after {@code server_del}.
 */
public class KeepAliveCleanupPlan {

    private final Set<String> removedHosts;

    private final String deleter;

    private final Set<String> targets;

    private final long deleteCutoffEpochMillis;

    @JsonCreator
    public KeepAliveCleanupPlan(
            @JsonProperty("removedHosts") Set<String> removedHosts,
            @JsonProperty("deleter") String deleter,
            @JsonProperty("targets") Set<String> targets,
            @JsonProperty("deleteCutoffEpochMillis") long deleteCutoffEpochMillis) {
        this.removedHosts = removedHosts;
        this.deleter = deleter;
        this.targets = targets;
        this.deleteCutoffEpochMillis = deleteCutoffEpochMillis;
    }

    public Set<String> getRemovedHosts() {
        return removedHosts;
    }

    public String getDeleter() {
        return deleter;
    }

    public Set<String> getTargets() {
        return targets;
    }

    public long getDeleteCutoffEpochMillis() {
        return deleteCutoffEpochMillis;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (o == null || getClass() != o.getClass()) {
            return false;
        }
        KeepAliveCleanupPlan that = (KeepAliveCleanupPlan) o;
        return deleteCutoffEpochMillis == that.deleteCutoffEpochMillis
                && Objects.equals(removedHosts, that.removedHosts)
                && Objects.equals(deleter, that.deleter)
                && Objects.equals(targets, that.targets);
    }

    @Override
    public int hashCode() {
        return Objects.hash(removedHosts, deleter, targets, deleteCutoffEpochMillis);
    }

    @Override
    public String toString() {
        return "KeepAliveCleanupPlan{" +
                "removedHosts=" + removedHosts +
                ", deleter='" + deleter + '\'' +
                ", targets=" + targets +
                ", deleteCutoffEpochMillis=" + deleteCutoffEpochMillis +
                '}';
    }
}
