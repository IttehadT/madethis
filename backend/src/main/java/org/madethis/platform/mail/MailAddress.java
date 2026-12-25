/*
 * Use Jakarta Mail's strict parser for one plain external mailbox.
 * The dashboard supplies an address, never a list, header or display name.
 * Restrict the local part to ordinary ASCII and reject embedded controls.
 * Canonical case also keeps suppression and verification keys consistent.
 * Platform addresses are reserved for the server-generated sender.
 * The same validator serves forwarding, composing and incoming metadata.
 */
package org.madethis.platform.mail;

import jakarta.mail.internet.*; // Parse and validate a single Internet address.
import java.util.Locale;

final class MailAddress {
    private MailAddress() {}

    static String one(String value) {
        if (value==null || value.length()>254 || !value.matches("[A-Za-z0-9_+.!#$%&'*=/^~-]{1,64}@[A-Za-z0-9.-]+"))
            throw new Mailbox.Problem("INVALID_ADDRESS");
        try {
            var parsed = new InternetAddress(value,true);
            parsed.validate(); // Catch malformed dots, empty atoms and incomplete domains.
            String host = value.substring(value.indexOf('@')+1);
            if (!host.matches(".+\\.[A-Za-z]{2,63}") || !value.equals(parsed.getAddress()))
                throw new Mailbox.Problem("INVALID_ADDRESS");
            for (var label : host.split("\\.")) java.net.IDN.toASCII(label,java.net.IDN.USE_STD3_ASCII_RULES);
            return value.toLowerCase(Locale.ROOT);
        } catch (AddressException | IllegalArgumentException invalid) {
            throw new Mailbox.Problem("INVALID_ADDRESS"); // Never echo attacker-controlled headers.
        }
    }

    static String external(String value, String domain) {
        String address = one(value);
        if (address.endsWith("@"+domain) || address.endsWith("."+domain)) throw new Mailbox.Problem("INVALID_ADDRESS");
        return address;
    }
}
