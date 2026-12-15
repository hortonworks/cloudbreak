package com.sequenceiq.flow.core.chain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class FlowEventChainFactoryResolverTest {

    private final FlowEventChainFactoryResolver underTest = new FlowEventChainFactoryResolver();

    private final FlowEventChainFactory<?> parentFactory = mock(FlowEventChainFactory.class);

    private final FlowEventChainFactory<?> childFactory = mock(FlowEventChainFactory.class);

    @BeforeEach
    void setUp() {
        when(parentFactory.getName()).thenReturn("Parent");
        when(childFactory.getName()).thenReturn("Child");
        ReflectionTestUtils.setField(underTest, "flowEventChainFactories", List.of(parentFactory, childFactory));
    }

    @Test
    void findsTheFactoryOfARootChain() {
        assertThat(underTest.findByChainType("Parent")).containsSame(parentFactory);
    }

    @Test
    void findsTheFactoryOfANestedChainByItsLastSegment() {
        assertThat(underTest.findByChainType("Parent/Child")).containsSame(childFactory);
    }

    @Test
    void findsNothingForAnUnknownOrMissingChainType() {
        assertThat(underTest.findByChainType("Parent/Unknown")).isEmpty();
        assertThat(underTest.findByChainType(null)).isEmpty();
    }

    @Test
    void leafChainTypeIsTheLastSegment() {
        assertThat(underTest.leafChainType("Grandparent/Parent/Child")).isEqualTo("Child");
        assertThat(underTest.leafChainType("Child")).isEqualTo("Child");
    }
}
