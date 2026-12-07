package com.sequenceiq.it.cloudbreak.preflight;

public record QuotaStatus(String metric, double limit, double usage) {

    public double headroom() {
        return limit - usage;
    }
}
