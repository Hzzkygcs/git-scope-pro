package review;

import com.intellij.ide.BrowserUtil;
import com.intellij.ui.JBColor;
import com.intellij.ui.components.ActionLink;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBTextArea;
import com.intellij.ui.components.panels.VerticalLayout;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JPanel;
import javax.swing.text.View;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.event.ActionListener;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.FormatStyle;
import java.util.function.IntSupplier;

/** One comment thread with its actions, shown in the tool window and inside the diff. */
final class PrThreadPanel extends JPanel {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT);

    /**
     * @param textWidth  width to wrap the comments at
     * @param onLocation opens the commented line; null to leave the location out
     */
    PrThreadPanel(@NotNull PrReviewService service, @NotNull String url, @NotNull PrThread thread,
                  @NotNull IntSupplier textWidth, @Nullable Runnable onLocation) {
        super(new VerticalLayout(JBUI.scale(4)));
        setBackground(UIUtil.getPanelBackground());
        setBorder(JBUI.Borders.compound(JBUI.Borders.customLine(JBColor.border(), 1), JBUI.Borders.empty(6, 8)));

        if (onLocation != null) add(location(thread.anchor(), onLocation));
        for (PrComment comment : thread.comments()) {
            JBLabel header = plainLabel(comment.author() + "  " + formatDate(comment.createdOn()));
            header.setFont(header.getFont().deriveFont(Font.BOLD));
            add(header);
            add(new WrappedText(comment.text(), textWidth));
        }

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT, JBUI.scale(10), 0));
        actions.setOpaque(false);
        if (thread.resolved()) actions.add(new JBLabel("Resolved", UIUtil.ComponentStyle.SMALL));
        actions.add(new ActionLink("Reply", (ActionListener) e -> service.composeReply(url, thread)));
        actions.add(new ActionLink(thread.resolved() ? "Reopen" : "Resolve",
                (ActionListener) e -> service.setResolved(url, thread, !thread.resolved())));
        String web = thread.comments().getFirst().url();
        if (web != null && web.startsWith("https://")) {
            actions.add(new ActionLink("Open in browser", (ActionListener) e -> BrowserUtil.browse(web)));
        }
        add(actions);
    }

    private static JPanel location(@Nullable PrThread.Anchor anchor, Runnable onLocation) {
        JPanel panel = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        panel.setOpaque(false);
        if (anchor == null) {
            panel.add(new JBLabel("General comment"));
            return panel;
        }
        Integer line = anchor.newLine() != null ? anchor.newLine() : anchor.oldLine();
        String suffix = line == null ? " (no current line)" : anchor.newLine() == null ? ":" + line + " (old)" : ":" + line;
        ActionLink link = new ActionLink(anchor.path().substring(anchor.path().lastIndexOf('/') + 1) + suffix,
                (ActionListener) e -> onLocation.run());
        link.setToolTipText(com.intellij.openapi.util.text.StringUtil.escapeXmlEntities(anchor.path()));
        panel.add(link);
        return panel;
    }

    /** A label showing text of others as is, never as HTML. */
    private static JBLabel plainLabel(String text) {
        JBLabel label = new JBLabel();
        label.putClientProperty("html.disable", Boolean.TRUE);
        label.setText(text);
        return label;
    }

    private static String formatDate(String iso) {
        try {
            return DATE.format(OffsetDateTime.parse(iso).atZoneSameInstant(ZoneId.systemDefault()));
        } catch (DateTimeParseException e) {
            return iso;
        }
    }

    /** Selectable text that knows its height at the given width before it is laid out. */
    private static final class WrappedText extends JBTextArea {
        private final IntSupplier width;

        WrappedText(String text, IntSupplier width) {
            super(text);
            this.width = width;
            setEditable(false);
            setLineWrap(true);
            setWrapStyleWord(true);
            setOpaque(false);
            setBorder(JBUI.Borders.empty());
            setFont(UIUtil.getLabelFont());
        }

        @Override
        public Dimension getPreferredSize() {
            if (width == null) return super.getPreferredSize();
            int wrapAt = Math.max(JBUI.scale(120), width.getAsInt());
            View view = getUI().getRootView(this);
            view.setSize(wrapAt, Integer.MAX_VALUE);
            return new Dimension(wrapAt, (int) Math.ceil(view.getPreferredSpan(View.Y_AXIS)));
        }

        @Override
        public Dimension getMinimumSize() {
            return new Dimension(0, getPreferredSize().height);
        }
    }
}
