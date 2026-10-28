package com.sequenceiq.cloudbreak.validation;

import java.util.List;

public record InstanceTypeCandidates(String groupName, String instanceType, List<String> fallbackInstanceTypes) {
}
