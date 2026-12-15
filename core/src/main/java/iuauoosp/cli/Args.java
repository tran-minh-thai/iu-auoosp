// SPDX-License-Identifier: MIT
package iuauoosp.cli;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Minimal {@code --key value} / {@code --flag} parser with no external dependency. */
public final class Args {

    private final Map<String, String> values = new HashMap<>();
    private final Set<String> flags = new HashSet<>();

    public static Args parse(String[] argv) {
        Args args = new Args();
        for (int i = 0; i < argv.length; i++) {
            String token = argv[i];
            if (!token.startsWith("--")) {
                throw new IllegalArgumentException("Unexpected token: " + token);
            }
            String key = token.substring(2);
            // "--order-seed 1" arriving as ONE token (a shell that does not split an unquoted
            // variable) used to become a flag named "order-seed 1" that nothing read, so the
            // option was silently not applied. A key never holds whitespace.
            if (key.chars().anyMatch(Character::isWhitespace)) {
                throw new IllegalArgumentException("One token holds an option and its value: '" + token
                        + "'. Pass them as two arguments.");
            }
            if (i + 1 < argv.length && !argv[i + 1].startsWith("--")) {
                args.values.put(key, argv[++i]);
            } else {
                args.flags.add(key);
            }
        }
        return args;
    }

    public String require(String key) {
        String v = values.get(key);
        if (v == null) {
            throw new IllegalArgumentException("Missing required argument --" + key);
        }
        return v;
    }

    public String get(String key, String fallback) {
        return values.getOrDefault(key, fallback);
    }

    public int getInt(String key, int fallback) {
        String v = values.get(key);
        return v == null ? fallback : Integer.parseInt(v);
    }

    public boolean flag(String key) {
        return flags.contains(key);
    }
}
