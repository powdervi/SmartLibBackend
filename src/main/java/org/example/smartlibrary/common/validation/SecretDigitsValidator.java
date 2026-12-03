package org.example.smartlibrary.common.validation;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

public class SecretDigitsValidator implements ConstraintValidator<SecretDigits, char[]> {

    private int min;
    private int max;

    @Override
    public void initialize(SecretDigits annotation) {
        this.min = annotation.min();
        this.max = annotation.max();
    }

    @Override
    public boolean isValid(char[] value, ConstraintValidatorContext context) {
        if (value == null) {
            return true;
        }
        if (value.length < min || value.length > max) {
            return false;
        }
        for (char c : value) {
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }
}
