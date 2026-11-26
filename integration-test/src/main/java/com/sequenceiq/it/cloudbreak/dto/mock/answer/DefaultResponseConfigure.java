package com.sequenceiq.it.cloudbreak.dto.mock.answer;

import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import jakarta.ws.rs.client.Entity;
import jakarta.ws.rs.core.Response;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sequenceiq.it.cloudbreak.dto.CloudbreakTestDto;
import com.sequenceiq.it.cloudbreak.dto.mock.CheckCount;
import com.sequenceiq.it.cloudbreak.dto.mock.Method;
import com.sequenceiq.it.cloudbreak.dto.mock.Verification;
import com.sequenceiq.it.cloudbreak.dto.mock.verification.TextBodyContainsVerification;
import com.sequenceiq.it.cloudbreak.dto.mock.verification.TextBodyLambdaVerification;
import com.sequenceiq.it.cloudbreak.dto.mock.verification.VerificationContext;
import com.sequenceiq.it.cloudbreak.exception.TestFailException;
import com.sequenceiq.it.cloudbreak.mock.ExecuteQueryToMockInfrastructure;
import com.sequenceiq.it.cloudbreak.testcase.mock.response.MockResponse;
import com.sequenceiq.it.verification.Call;

public class DefaultResponseConfigure<T extends CloudbreakTestDto, R> {
    private final Method method;

    private final String path;

    private final T testDto;

    private final ExecuteQueryToMockInfrastructure executeQuery;

    private final Map<String, String> pathVariables = new HashMap<>();

    private final Map<String, String> parameters = new HashMap<>();

    private final List<Verification> verifications = new LinkedList<>();

    private ParameterCheck parameterCheck;

    private boolean crnless;

    private int delayMillis;

    public DefaultResponseConfigure(Method method, String path, T testDto, ExecuteQueryToMockInfrastructure executeQuery) {
        this.method = method;
        this.path = path;
        this.executeQuery = executeQuery;
        this.testDto = testDto;
    }

    public Method getMethod() {
        return method;
    }

    public String getPath() {
        return path;
    }

    public DefaultResponseConfigure<T, R> atLeast(int atLeast) {
        verifications.add(CheckCount.atLeast(atLeast));
        return this;
    }

    public DefaultResponseConfigure<T, R> times(int times) {
        verifications.add(CheckCount.times(times));
        return this;
    }

    public T verify() {
        String callsJson;
        if (crnless) {
            callsJson = executeQuery.execute("/tests/calls", w -> w.queryParam("path", pathReplaced(path)), r -> r.readEntity(String.class));
        } else {
            callsJson = executeQuery.execute("/tests/calls/" + testDto.getCrn(),
                    w -> w.queryParam("path", pathReplaced(path)),
                    r -> r.readEntity(String.class));
        }
        Call[] calls;
        try {
            calls = new ObjectMapper().readValue(callsJson, Call[].class);
        } catch (JsonProcessingException e) {
            throw new TestFailException("Cannot deserialize calls: " + e.getMessage(), e);
        }
        if (calls == null) {
            calls = new Call[0];
        }
        List<Call> collect = Arrays.stream(calls)
                .filter(this::isPathMatched)
                .filter(call -> call.getMethod().equalsIgnoreCase(method.toString()))
                .filter(call -> parameterCheck(call.getParameters()))
                .collect(Collectors.toList());
        VerificationContext verificationContext = new VerificationContext(collect);
        verifications.forEach(v -> {
            v.handle(path, method, verificationContext);
        });
        List<String> errors = verificationContext.getErrors();
        if (!errors.isEmpty()) {
            throw new TestFailException("URL verification failed: " + System.lineSeparator() + String.join(System.lineSeparator(), errors));
        }
        return testDto;
    }

    public T execute(Consumer<Response> proc, Entity body) {
        executeQuery.executeMethod(method, pathReplaced(path), parameters, body, proc, Function.identity());
        return testDto;
    }

    private boolean parameterCheck(Map<String, String> parameters) {
        if (this.parameterCheck == ParameterCheck.HAS_THESE_AND_ONLY_THESE) {
            return parameters.equals(this.parameters);
        } else {
            return this.parameters.entrySet().stream().allMatch(k -> {
                Optional<String> val = Optional.of(parameters.get(k.getKey()));
                return !val.isEmpty() && val.get().equals(k.getValue());
            });
        }
    }

    public DefaultResponseConfigure<T, R> bodyContains(String body, int times) {
        verifications.add(new TextBodyContainsVerification(body, times));
        return this;
    }

    public DefaultResponseConfigure<T, R> bodyContains(Set<String> body, int times) {
        for (String b : body) {
            verifications.add(new TextBodyContainsVerification(b, times));
        }
        return this;
    }

    public DefaultResponseConfigure<T, R> bodyCheck(Predicate<String> check) {
        verifications.add(new TextBodyLambdaVerification(check));
        return this;
    }

    public DefaultResponseConfigure<T, R> bodyCheck(Predicate<String> check, int times) {
        verifications.add(new TextBodyLambdaVerification(check, times));
        return this;
    }

    protected void pathVariableInternal(String name, String value) {
        pathVariables.put(name, value);
    }

    protected Map<String, String> pathVariables() {
        return pathVariables;
    }

    public T thenReturn(String message, int statusCode) {
        return thenReturn(message, statusCode, 1);
    }

    public T thenReturn(String message, int statusCode, int times) {
        return thenReturn(null, message, statusCode, times, null);
    }

    public T thenReturn(R retValue, String message, int statusCode, int times, String clss) {
        if (!parameters.isEmpty()) {
            throw new TestFailException("Mock thenReturn will not take into account url parameters.");
        }
        String crn = testDto.getCrn();
        if (crn != null) {
            pathVariable("mockUuid", crn);
        }
        String retType = clss;
        if (retType == null && retValue != null) {
            retType = retValue.getClass().getName();
        }
        Set<String> requestMatchers = null;
        if (!verifications.isEmpty()) {
            requestMatchers = verifications.stream().filter(v -> v instanceof TextBodyContainsVerification).map(
                    v -> ((TextBodyContainsVerification) v).getValue()).collect(Collectors.toSet());
        }
        MockResponse body = new MockResponse(retValue, message, getMethod().getHttpMethod().name(), getPath(), times, statusCode, retType, requestMatchers);
        body.setDelayMillis(delayMillis);
        executeQuery.executeConfigure(pathVariables(), body);
        return testDto;
    }

    /**
     * Configures the mock to wait the given number of milliseconds before responding. Useful for exercising client-side read timeouts/fetch budgets.
     *
     * @param millis the delay in milliseconds applied before the configured response is returned
     * @return this configurer for chaining
     */
    public DefaultResponseConfigure<T, R> withDelay(int millis) {
        this.delayMillis = millis;
        return this;
    }

    public T thenReturn(R retValue) {
        return thenReturn(retValue, null, 200, 1, null);
    }

    public T clearMockResponse() {
        String crn = testDto.getCrn();
        if (crn != null) {
            pathVariable("mockUuid", crn);
        }
        MockResponse body = new MockResponse(null, null, getMethod().getHttpMethod().name(), getPath(), 0, 200, null, null);
        executeQuery.executeClearConfigure(pathVariables(), body);
        return testDto;
    }

    public T thenReturn(R retValue, Class<?> clss) {
        return thenReturn(retValue, null, 200, 1, clss.getName());
    }

    public DefaultResponseConfigure<T, R> pathVariable(String name, String value) {
        pathVariableInternal(name, value);
        return this;
    }

    public DefaultResponseConfigure<T, R> parameters(Map<String, String> parameter) {
        parameters(parameter, ParameterCheck.HAS_THESE_AND_ONLY_THESE);
        return this;
    }

    public DefaultResponseConfigure<T, R> parameters(Map<String, String> parameter, ParameterCheck parameterCheck) {
        parametersInternal(parameter);
        this.parameterCheck = parameterCheck;
        return this;
    }

    private void parametersInternal(Map<String, String> parameter) {
        this.parameters.putAll(parameter);
    }

    private boolean isPathMatched(Call call) {
        return call.getUri().contains(pathReplaced(path));
    }

    private String pathReplaced(String path) {
        String replace = path;
        if (testDto.getCrn() != null) {
            replace = path.replace("{mockUuid}", testDto.getCrn());
        }
        for (Map.Entry<String, String> variable : pathVariables.entrySet()) {
            replace = replace.replace("{" + variable.getKey() + "}", variable.getValue());
        }
        return replace;
    }

    public DefaultResponseConfigure<T, R> crnless() {
        this.crnless = true;
        return this;
    }

    public enum ParameterCheck {
        HAS_THESE_PARAMETERS,
        HAS_THESE_AND_ONLY_THESE
    }
}
