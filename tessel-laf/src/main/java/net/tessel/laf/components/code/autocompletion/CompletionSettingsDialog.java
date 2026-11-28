package net.tessel.laf.components.code.autocompletion;

import java.awt.Component;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Window;
import java.util.function.Consumer;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSpinner;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingUtilities;

/**
 * A small modeless dialog that edits {@link CompletionSettings}; every change is applied
 * immediately through the given callback.
 */
public final class CompletionSettingsDialog {

    private CompletionSettingsDialog() {
    }

    /**
     * Shows the dialog.
     *
     * @param owner        component to centre on
     * @param initial      the current settings
     * @param apply        receives the settings after every change
     * @param clearHistory called by the "Clear usage history" button
     */
    public static void show(Component owner, CompletionSettings initial, Consumer<CompletionSettings> apply,
                            Runnable clearHistory) {
        Window w = owner == null ? null : SwingUtilities.getWindowAncestor(owner);
        JDialog dialog = new JDialog(w, "Completion Settings");
        JCheckBox enabled = new JCheckBox("Enable completion", initial.enabled());
        JCheckBox auto = new JCheckBox("Open automatically while typing", initial.autoTrigger());
        JSpinner delay = new JSpinner(new SpinnerNumberModel(initial.autoTriggerDelayMs(), 0, 2000, 25));
        JSpinner minPrefix = new JSpinner(new SpinnerNumberModel(initial.minPrefixLength(), 1, 10, 1));
        JCheckBox caseSensitive = new JCheckBox("Case-sensitive matching", initial.caseSensitive());
        JCheckBox docs = new JCheckBox("Show documentation", initial.showDocumentation());
        JCheckBox snippetsBox = new JCheckBox("Offer snippets", initial.snippetsEnabled());
        JSpinner max = new JSpinner(new SpinnerNumberModel(initial.maxResults(), 10, 2000, 10));
        Runnable push = () -> apply.accept(new CompletionSettings(enabled.isSelected(), auto.isSelected(),
                (Integer) delay.getValue(), (Integer) minPrefix.getValue(), caseSensitive.isSelected(),
                docs.isSelected(), snippetsBox.isSelected(), (Integer) max.getValue()));
        for (JCheckBox cb : new JCheckBox[] {enabled, auto, caseSensitive, docs, snippetsBox}) {
            cb.addActionListener(e -> push.run());
        }
        for (JSpinner sp : new JSpinner[] {delay, minPrefix, max}) {
            sp.addChangeListener(e -> push.run());
        }
        JPanel p = new JPanel(new GridBagLayout());
        p.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        GridBagConstraints c = new GridBagConstraints();
        c.anchor = GridBagConstraints.WEST;
        c.insets = new Insets(3, 3, 3, 3);
        c.gridx = 0;
        c.gridy = 0;
        c.gridwidth = 2;
        p.add(enabled, c);
        c.gridy++;
        p.add(auto, c);
        c.gridwidth = 1;
        c.gridy++;
        p.add(new JLabel("Delay (ms)"), c);
        c.gridx = 1;
        p.add(delay, c);
        c.gridx = 0;
        c.gridy++;
        p.add(new JLabel("Minimum prefix"), c);
        c.gridx = 1;
        p.add(minPrefix, c);
        c.gridx = 0;
        c.gridy++;
        p.add(new JLabel("Maximum results"), c);
        c.gridx = 1;
        p.add(max, c);
        c.gridx = 0;
        c.gridwidth = 2;
        c.gridy++;
        p.add(caseSensitive, c);
        c.gridy++;
        p.add(docs, c);
        c.gridy++;
        p.add(snippetsBox, c);
        c.gridy++;
        JButton clear = new JButton("Clear usage history");
        clear.addActionListener(e -> clearHistory.run());
        JButton close = new JButton("Close");
        close.addActionListener(e -> dialog.dispose());
        JPanel buttons = new JPanel();
        buttons.add(clear);
        buttons.add(close);
        p.add(buttons, c);
        dialog.setContentPane(p);
        dialog.pack();
        dialog.setLocationRelativeTo(owner);
        dialog.setVisible(true);
    }
}
