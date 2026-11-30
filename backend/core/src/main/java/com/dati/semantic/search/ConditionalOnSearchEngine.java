package com.dati.semantic.search;

import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.core.type.AnnotatedTypeMetadata;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Conditional(ConditionalOnSearchEngine.OnSearchEngine.class)
public @interface ConditionalOnSearchEngine {
    SearchEngineMode value();

    class OnSearchEngine implements Condition {
        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return metadata.getAnnotations().get(ConditionalOnSearchEngine.class)
                    .getEnum("value", SearchEngineMode.class).isSelected(context.getEnvironment());
        }
    }
}
