package com.sequenceiq.cloudbreak.orchestrator.host;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.apache.commons.collections4.MapUtils;

import com.sequenceiq.cloudbreak.orchestrator.model.GatewayConfig;
import com.sequenceiq.cloudbreak.orchestrator.state.ExitCriteriaModel;

public class OrchestratorStateParams implements Cloneable {

    private String state;

    private GatewayConfig primaryGatewayConfig;

    private Set<String> targetHostNames;

    private ExitCriteriaModel exitCriteriaModel;

    private OrchestratorStateRetryParams stateRetryParams;

    private Map<String, Object> stateParams = Map.of();

    private boolean concurrent;

    private String errorMessage = "";

    private boolean diagnosticsDisabled;

    public String getState() {
        return state;
    }

    public void setState(String state) {
        this.state = state;
    }

    public GatewayConfig getPrimaryGatewayConfig() {
        return primaryGatewayConfig;
    }

    public void setPrimaryGatewayConfig(GatewayConfig primaryGatewayConfig) {
        this.primaryGatewayConfig = primaryGatewayConfig;
    }

    public Set<String> getTargetHostNames() {
        return targetHostNames;
    }

    public void setTargetHostNames(Set<String> targetHostNames) {
        this.targetHostNames = targetHostNames;
    }

    public ExitCriteriaModel getExitCriteriaModel() {
        return exitCriteriaModel;
    }

    public void setExitCriteriaModel(ExitCriteriaModel exitCriteriaModel) {
        this.exitCriteriaModel = exitCriteriaModel;
    }

    public Optional<OrchestratorStateRetryParams> getStateRetryParams() {
        return Optional.ofNullable(stateRetryParams);
    }

    public void setStateRetryParams(OrchestratorStateRetryParams stateRetryParams) {
        this.stateRetryParams = stateRetryParams;
    }

    public Map<String, Object> getStateParams() {
        return stateParams;
    }

    public void setStateParams(Map<String, Object> stateParams) {
        this.stateParams = stateParams;
    }

    public boolean isParameterized() {
        return !MapUtils.isEmpty(stateParams);
    }

    public boolean isConcurrent() {
        return concurrent;
    }

    public void setConcurrent(boolean concurrent) {
        this.concurrent = concurrent;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }

    /**
     * @return true when the failure of the state must not be followed by a salt-bootstrap diagnostics call: for callers whose state is expected to
     * fail for reasons other than salt, e.g. the periodic trust status validation, which fails whenever the trust is broken
     */
    public boolean isDiagnosticsDisabled() {
        return diagnosticsDisabled;
    }

    public void setDiagnosticsDisabled(boolean diagnosticsDisabled) {
        this.diagnosticsDisabled = diagnosticsDisabled;
    }

    @Override
    public OrchestratorStateParams clone() throws CloneNotSupportedException {
        return (OrchestratorStateParams) super.clone();
    }

    @Override
    public String toString() {
        return "OrchestratorStateParams{" +
                "state='" + state + '\'' +
                ", primaryGatewayConfig=" + primaryGatewayConfig +
                ", targetHostNames=" + targetHostNames +
                ", exitCriteriaModel=" + exitCriteriaModel +
                ", stateRetryParams=" + stateRetryParams +
                ", stateParams=" + stateParams +
                ", concurrent=" + concurrent +
                ", errorMessage='" + errorMessage + '\'' +
                ", diagnosticsDisabled=" + diagnosticsDisabled +
                '}';
    }
}
