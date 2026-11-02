package com.sequenceiq.cloudbreak.cloud.model;

import java.util.Objects;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

public class HealthProbeParameters {

    private final String path;

    private final int port;

    private final NetworkProtocol protocol;

    private final int interval;

    private final int probeDownThreshold;

    /**
     * Optional provider-side name of the health probe. Only needed when several probes share the same port, e.g. when
     * target groups probe different paths; providers that key probes by port (Azure) use it to keep them apart.
     */
    private final String name;

    /**
     * Whether a provider may change the health check of an existing target group to these parameters. Off by default, so target groups
     * keep the health check they were created with; set it only for probes whose path is meant to be reconciled on existing load balancers.
     */
    private final boolean healthCheckPathUpdateAllowed;

    public HealthProbeParameters(String healthCheckPath, int healthCheckPort, NetworkProtocol healthCheckProtocol, int healthCheckInterval,
            int healthCheckProbeDownThreshold) {
        this(healthCheckPath, healthCheckPort, healthCheckProtocol, healthCheckInterval, healthCheckProbeDownThreshold, null, false);
    }

    @JsonCreator
    public HealthProbeParameters(
            @JsonProperty("healthCheckPath") @JsonAlias("path") String healthCheckPath,
            @JsonProperty("healthCheckPort") @JsonAlias("port") int healthCheckPort,
            @JsonProperty("healthCheckProtocol") @JsonAlias("protocol") NetworkProtocol healthCheckProtocol,
            @JsonProperty("healthCheckInterval") @JsonAlias("interval") int healthCheckInterval,
            @JsonProperty("healthCheckProbeDownThreshold") @JsonAlias("probeDownThreshold") int healthCheckProbeDownThreshold,
            @JsonProperty("healthCheckName") @JsonAlias("name") String healthCheckName,
            @JsonProperty("healthCheckPathUpdateAllowed") boolean healthCheckPathUpdateAllowed) {
        this.path = healthCheckPath;
        this.port = healthCheckPort;
        this.protocol = healthCheckProtocol;
        this.interval = healthCheckInterval;
        this.probeDownThreshold = healthCheckProbeDownThreshold;
        this.name = healthCheckName;
        this.healthCheckPathUpdateAllowed = healthCheckPathUpdateAllowed;
    }

    public String getPath() {
        return path;
    }

    public int getPort() {
        return port;
    }

    public NetworkProtocol getProtocol() {
        return protocol;
    }

    public int getInterval() {
        return interval;
    }

    public int getProbeDownThreshold() {
        return probeDownThreshold;
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public String getName() {
        return name;
    }

    @JsonInclude(JsonInclude.Include.NON_DEFAULT)
    public boolean isHealthCheckPathUpdateAllowed() {
        return healthCheckPathUpdateAllowed;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof HealthProbeParameters that)) {
            return false;
        }
        return port == that.port
                && interval == that.interval
                && healthCheckPathUpdateAllowed == that.healthCheckPathUpdateAllowed
                && Objects.equals(path, that.path)
                && Objects.equals(protocol, that.protocol)
                && Objects.equals(probeDownThreshold, that.probeDownThreshold)
                && Objects.equals(name, that.name);
    }

    @Override
    public int hashCode() {
        return Objects.hash(path, port, protocol, interval, probeDownThreshold, name, healthCheckPathUpdateAllowed);
    }

    @Override
    public String toString() {
        return "HealthProbeParameters{" +
                "path='" + path + '\'' +
                ", port=" + port +
                ", protocol='" + protocol + '\'' +
                ", interval=" + interval +
                ", probeDownThreshold='" + probeDownThreshold + '\'' +
                ", name='" + name + '\'' +
                ", healthCheckPathUpdateAllowed=" + healthCheckPathUpdateAllowed +
                '}';
    }
}
