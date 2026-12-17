package review;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.ValidationInfo;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextArea;
import com.intellij.util.ui.JBUI;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JComponent;

/** Asks for the Markdown text of a comment. */
final class PrCommentDialog extends DialogWrapper {

    private final JBTextArea textArea;

    PrCommentDialog(@NotNull Project project, @NotNull String title, @NotNull String text, @Nullable String error) {
        super(project);
        textArea = new JBTextArea(text, 8, 60);
        textArea.setLineWrap(true);
        textArea.setWrapStyleWord(true);
        textArea.setMargin(JBUI.insets(6));
        textArea.getEmptyText().setText("Comment (Markdown)");
        setTitle(title);
        setOKButtonText("Comment");
        init();
        if (error != null) setErrorText(error);
    }

    String getText() {
        return textArea.getText().trim();
    }

    @Override
    protected @Nullable ValidationInfo doValidate() {
        return getText().isEmpty() ? new ValidationInfo("Enter a comment", textArea) : null;
    }

    @Override
    protected JComponent createCenterPanel() {
        return new JBScrollPane(textArea);
    }

    @Override
    public JComponent getPreferredFocusedComponent() {
        return textArea;
    }
}
