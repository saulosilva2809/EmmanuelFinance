package com.emmanuelfinance.shared.validators;

import java.util.Arrays;

public class EmailValidator {

    public static boolean isValid(String email) {
        if (email == null) {
            return false;
        }

        String trimmed = email.trim();
        int atIndex = trimmed.indexOf('@');

        if (trimmed.isEmpty() || trimmed.length() > 254 || atIndex <= 0 || atIndex != trimmed.lastIndexOf('@')) {
            return false;
        }

        String local = trimmed.substring(0, atIndex);
        String domain = trimmed.substring(atIndex + 1);

        return isValidLocal(local) && isValidDomain(domain);
    }

    private static boolean isValidLocal(String local) {
        return local.length() <= 64
                && !local.startsWith(".")
                && !local.endsWith(".")
                && !local.contains("..")
                && local.matches("[A-Za-z0-9!#$%&'*+/=?^_`{|}~.-]+");
    }

    private static boolean isValidDomain(String domain) {
        if (domain.length() > 253 || domain.startsWith(".") || domain.endsWith(".") || domain.contains("..")) {
            return false;
        }

        String[] labels = domain.split("\\.", -1);
        if (labels.length < 2) {
            return false;
        }

        String tld = labels[labels.length - 1];
        boolean validTld = tld.length() >= 2 && !tld.matches("\\d+");

        return validTld && Arrays.stream(labels).allMatch(EmailValidator::isValidLabel);
    }

    private static boolean isValidLabel(String label) {
        return label.length() >= 1
                && label.length() <= 63
                && !label.startsWith("-")
                && !label.endsWith("-")
                && label.matches("[A-Za-z0-9-]+");
    }
}

