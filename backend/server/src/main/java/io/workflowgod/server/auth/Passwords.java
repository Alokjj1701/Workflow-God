package io.workflowgod.server.auth;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/**
 * Password hashing with PBKDF2-HMAC-SHA256 from the JDK, so there is nothing extra to install.
 * Stored as {@code pbkdf2$<iterations>$<salt>$<hash>}; the iteration count travels with the hash,
 * so it can be raised later without breaking old passwords.
 */
public final class Passwords {

    static final int ITERATIONS = 210_000;
    private static final SecureRandom RANDOM = new SecureRandom();
    public static final int MIN_LENGTH = 10;

    private Passwords() {
    }

    public static String hash(String password) {
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        return "pbkdf2$" + ITERATIONS + "$" + b64(salt) + "$" + b64(derive(password, salt, ITERATIONS));
    }

    public static boolean matches(String password, String stored) {
        if (password == null || stored == null) {
            return false;
        }
        String[] p = stored.split("\\$");
        if (p.length != 4 || !p[0].equals("pbkdf2")) {
            return false;
        }
        byte[] salt = Base64.getDecoder().decode(p[2]);
        byte[] want = Base64.getDecoder().decode(p[3]);
        return MessageDigest.isEqual(want, derive(password, salt, Integer.parseInt(p[1])));
    }

    /** A plain reason a new password isn't good enough, or null when it is. */
    public static String problem(String password) {
        if (password == null || password.length() < MIN_LENGTH) {
            return "Use at least " + MIN_LENGTH + " characters";
        }
        if (password.length() > 200) {
            return "Use at most 200 characters";
        }
        boolean letter = password.chars().anyMatch(Character::isLetter);
        boolean other = password.chars().anyMatch(c -> !Character.isLetter(c));
        if (!letter || !other) {
            return "Mix letters with numbers or symbols";
        }
        if (easyToGuess(password)) {
            return "That password is too easy to guess. Try a few unrelated words with a number or symbol";
        }
        return null;
    }

    /** Like {@link #problem(String)}, and also refuses passwords built from the person's own id or name. */
    public static String problem(String password, String userId, String name) {
        String p = problem(password);
        if (p != null) {
            return p;
        }
        String lower = password.toLowerCase(Locale.ROOT);
        List<String> parts = new ArrayList<>();
        if (userId != null) {
            parts.addAll(Arrays.asList(userId.toLowerCase(Locale.ROOT).split("[^a-z0-9]+")));
        }
        if (name != null) {
            parts.addAll(Arrays.asList(name.toLowerCase(Locale.ROOT).split("[^\\p{L}0-9]+")));
        }
        for (String part : parts) {
            if (part.length() >= 4 && lower.contains(part)) {
                return "Don't use your name or user id in your password";
            }
        }
        return null;
    }

    /** Words people pick most often, checked with numbers and symbols taken out ("Password123!" is "password"). */
    private static final Set<String> COMMON = loadCommon();

    private static Set<String> loadCommon() {
        try (var in = Passwords.class.getResourceAsStream("/common-passwords.txt")) {
            if (in == null) {
                return Set.of();
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().map(String::strip)
                    .filter(l -> !l.isEmpty() && !l.startsWith("#")).map(l -> l.toLowerCase(Locale.ROOT))
                    .collect(Collectors.toUnmodifiableSet());
        } catch (IOException e) {
            return Set.of();
        }
    }

    static boolean easyToGuess(String password) {
        String lower = password.toLowerCase(Locale.ROOT);
        String letters = lower.replaceAll("[^\\p{L}]", "");
        // "P@ssw0rd" is "password" written with look-alike characters
        String plain = lower.replace('@', 'a').replace('4', 'a').replace('0', 'o').replace('1', 'i').replace('!', 'i')
                .replace('3', 'e').replace('5', 's').replace('$', 's').replace('7', 't').replaceAll("[^\\p{L}]", "");
        if (letters.length() < 3 || COMMON.contains(lower) || COMMON.contains(letters) || COMMON.contains(plain)
                || COMMON.contains(plain.replace('i', 'l'))) {
            return true;
        }
        // a common word that makes up most of it, with a little added ("Passw0rd2027", "dragonfly1")
        for (String word : COMMON) {
            if (word.length() >= 5 && word.length() * 2 >= Math.max(letters.length(), 1) + 1
                    && (letters.contains(word) || plain.contains(word))) {
                return true;
            }
        }
        // the same few characters over and over ("aaaa1111", "abab1212")
        if (lower.chars().distinct().count() <= 4) {
            return true;
        }
        // runs along the keyboard or the alphabet make up most of it
        String[] runs = {"qwertyuiop", "asdfghjkl", "zxcvbnm", "abcdefghijklmnopqrstuvwxyz", "1234567890"};
        int inRuns = 0;
        for (int i = 0; i + 3 <= lower.length(); i++) {
            String tri = lower.substring(i, i + 3);
            for (String r : runs) {
                if (r.contains(tri)) {
                    inRuns++;
                    break;
                }
            }
        }
        return inRuns >= lower.length() - 3;
    }

    /** A random password for people an admin creates without one. */
    public static String random() {
        String chars = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 14; i++) {
            sb.append(chars.charAt(RANDOM.nextInt(chars.length())));
        }
        String p = sb.insert(7, '-').append(RANDOM.nextInt(10)).toString();
        return easyToGuess(p) ? random() : p;
    }

    private static byte[] derive(String password, byte[] salt, int iterations) {
        try {
            PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, iterations, 256);
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String b64(byte[] b) {
        return Base64.getEncoder().withoutPadding().encodeToString(b);
    }
}
