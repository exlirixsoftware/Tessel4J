package net.tessel.laf.components.code.autocompletion;

import java.util.Objects;

/**
 * One parameter of a {@link SignatureInformation}.
 *
 * @param label         the parameter as displayed, e.g. {@code "int index"}
 * @param documentation optional description, or {@code null}
 */
public record ParameterInformation(String label, String documentation) {

    /**
     * Validates the label.
     */
    public ParameterInformation {
        Objects.requireNonNull(label, "label");
    }
}
