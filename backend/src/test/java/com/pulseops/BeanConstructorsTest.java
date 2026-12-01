package com.pulseops;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;

/**
 * Spring can only create a bean with several constructors when one is marked {@code @Autowired}
 * or one takes no arguments. Otherwise the application fails at startup, which only the database
 * tests would notice. This check needs no database and runs with every build.
 */
class BeanConstructorsTest {

    @Test
    void everyBeanHasAConstructorSpringCanChoose() throws ClassNotFoundException {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(true);
        List<String> ambiguous = new ArrayList<>();
        int checked = 0;
        for (BeanDefinition definition : scanner.findCandidateComponents("com.pulseops")) {
            Class<?> type = Class.forName(definition.getBeanClassName());
            checked++;
            Constructor<?>[] constructors = type.getDeclaredConstructors();
            if (constructors.length <= 1) continue;
            boolean marked = Arrays.stream(constructors).anyMatch(c -> c.isAnnotationPresent(Autowired.class));
            boolean noArguments = Arrays.stream(constructors).anyMatch(c -> c.getParameterCount() == 0);
            if (!marked && !noArguments) ambiguous.add(type.getName());
        }
        assertThat(checked).as("beans found by the scan").isGreaterThan(50);
        assertThat(ambiguous).as("beans with several constructors and none marked @Autowired").isEmpty();
    }
}
