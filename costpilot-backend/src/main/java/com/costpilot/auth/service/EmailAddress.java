package com.costpilot.auth.service;

import java.util.Locale;
import java.util.regex.Pattern;

public final class EmailAddress {

    private static final Pattern BASIC_EMAIL = Pattern.compile(
            "^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$"
    );

    private EmailAddress() {
    }

    public static String normalize(String email) {
        return email == null ? "" : email.strip().toLowerCase(Locale.ROOT);
    }

    public static boolean isValid(String email) {
        return email != null && BASIC_EMAIL.matcher(email).matches();
    }
}
