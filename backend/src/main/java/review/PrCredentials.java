package review;

import com.intellij.credentialStore.CredentialAttributes;
import com.intellij.credentialStore.CredentialAttributesKt;
import com.intellij.credentialStore.Credentials;
import com.intellij.ide.passwordSafe.PasswordSafe;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/** The Bitbucket login, kept in the IDE's Password Safe. Slow: not for the EDT. */
public final class PrCredentials {

    private static final CredentialAttributes BITBUCKET =
            new CredentialAttributes(CredentialAttributesKt.generateServiceName("Git Scope", "bitbucket.org"));

    private PrCredentials() {
    }

    public static @Nullable Credentials load() {
        return PasswordSafe.getInstance().get(BITBUCKET);
    }

    /** Stores the login; an empty token removes it. */
    public static void store(@NotNull String email, @NotNull String token) {
        PasswordSafe.getInstance().set(BITBUCKET, token.isEmpty() ? null : new Credentials(email, token));
    }

    /** The Authorization header: Basic with an account email, else Bearer. Null when no token is stored. */
    public static @Nullable String authorizationHeader() {
        Credentials credentials = load();
        String token = credentials == null ? null : credentials.getPasswordAsString();
        if (token == null || token.isEmpty()) return null;
        String email = credentials.getUserName();
        if (email == null || email.isEmpty()) return "Bearer " + token;
        return "Basic " + Base64.getEncoder().encodeToString((email + ":" + token).getBytes(StandardCharsets.UTF_8));
    }
}
