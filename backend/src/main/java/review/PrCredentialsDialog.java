package review;

import com.intellij.credentialStore.Credentials;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.ui.components.JBPasswordField;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.FormBuilder;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JComponent;

/** Edits the Bitbucket login stored by {@link PrCredentials}. */
public final class PrCredentialsDialog extends DialogWrapper {

    private final JBTextField emailField = new JBTextField(30);
    private final JBPasswordField tokenField = new JBPasswordField();

    private PrCredentialsDialog(@Nullable Project project, @Nullable String message, @Nullable Credentials stored) {
        super(project);
        if (stored != null) {
            emailField.setText(stored.getUserName());
            tokenField.setText(stored.getPasswordAsString());
        }
        setTitle("Bitbucket API Token");
        init();
        if (message != null) setErrorText(message);
    }

    /** Shows the dialog from any thread; {@code onStored} runs on the EDT after the login was saved. */
    public static void askLater(@Nullable Project project, @Nullable String message, @NotNull Runnable onStored) {
        ModalityState modality = ModalityState.defaultModalityState();
        var application = ApplicationManager.getApplication();
        application.executeOnPooledThread(() -> {
            Credentials stored = PrCredentials.load();
            application.invokeLater(() -> {
                if (project != null && project.isDisposed()) return;
                PrCredentialsDialog dialog = new PrCredentialsDialog(project, message, stored);
                if (!dialog.showAndGet()) return;
                String email = dialog.emailField.getText().trim();
                String token = new String(dialog.tokenField.getPassword()).trim();
                application.executeOnPooledThread(() -> {
                    PrCredentials.store(email, token);
                    application.invokeLater(onStored, modality);
                });
            }, modality);
        });
    }

    @Override
    protected JComponent createCenterPanel() {
        return FormBuilder.createFormBuilder()
                .addLabeledComponent("Atlassian account email:", emailField)
                .addTooltip("Leave empty for a repository or workspace access token")
                .addLabeledComponent("API token:", tokenField)
                .addTooltip("Needs the scope read:pullrequest:bitbucket. Stored in the IDE's Password Safe; empty removes it")
                .getPanel();
    }

    @Override
    public JComponent getPreferredFocusedComponent() {
        return emailField;
    }
}
