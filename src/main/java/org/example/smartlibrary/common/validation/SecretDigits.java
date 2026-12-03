package org.example.smartlibrary.common.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * A {@code char[]} secret (PIN/PUK) made of ASCII digits only, {@code min..max} long. The message never
 * echoes the rejected value. {@code null} is valid here; combine with {@code @NotNull}.
 */
@Target({ElementType.FIELD, ElementType.RECORD_COMPONENT, ElementType.PARAMETER})
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = SecretDigitsValidator.class)
public @interface SecretDigits {

    int min();

    int max();

    String message() default "must be {min}-{max} digits";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
