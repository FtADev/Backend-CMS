package com.cms.auth.service;

import com.cms.common.exception.ApiException;
import com.cms.security.SecurityProperties;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PasswordPolicyTest {

    private final PasswordPolicy policy = new PasswordPolicy(new SecurityProperties(
            null, null, null, new SecurityProperties.Password(12, 72), null, null));

    @Test
    void acceptsACompliantPassword() {
        assertThatCode(() -> policy.validate("CorrectHorseBattery1", "user@example.test", "password"))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsShortPasswords() {
        assertThatThrownBy(() -> policy.validate("short", "user@example.test", "password"))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getCode().name()).isEqualTo("VALIDATION_FAILED");
                    assertThat(ex.getFields()).singleElement()
                            .satisfies(field -> assertThat(field.code()).isEqualTo("PASSWORD_TOO_SHORT"));
                });
    }

    @Test
    void rejectsPasswordsLongerThanSeventyTwoBytes() {
        String tooLong = "a".repeat(73);
        assertThatThrownBy(() -> policy.validate(tooLong, "user@example.test", "password"))
                .isInstanceOfSatisfying(ApiException.class, ex ->
                        assertThat(ex.getFields()).singleElement()
                                .satisfies(field -> assertThat(field.code()).isEqualTo("PASSWORD_TOO_LONG")));
    }

    @Test
    void rejectsCommonPasswords() {
        assertThatThrownBy(() -> policy.validate("password1234", "user@example.test", "password"))
                .isInstanceOfSatisfying(ApiException.class, ex ->
                        assertThat(ex.getFields()).singleElement()
                                .satisfies(field -> assertThat(field.code()).isEqualTo("PASSWORD_TOO_COMMON")));
    }

    @Test
    void rejectsPasswordEqualToEmail() {
        assertThatThrownBy(() -> policy.validate("someone@example.test", "someone@example.test", "password"))
                .isInstanceOfSatisfying(ApiException.class, ex ->
                        assertThat(ex.getFields()).singleElement()
                                .satisfies(field -> assertThat(field.code()).isEqualTo("PASSWORD_EQUALS_EMAIL")));
    }
}
