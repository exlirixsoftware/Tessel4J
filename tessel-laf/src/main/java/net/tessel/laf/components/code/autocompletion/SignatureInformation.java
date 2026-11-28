package net.tessel.laf.components.code.autocompletion;

import java.util.List;
import java.util.Objects;

/**
 * One callable signature (an overload) shown by signature help.
 *
 * @param name          method or constructor name
 * @param returnType    return type for display, or {@code null} for constructors
 * @param parameters    the parameters in order
 * @param varargs       whether the last parameter is a varargs parameter
 * @param documentation optional description, or {@code null}
 */
public record SignatureInformation(String name, String returnType, List<ParameterInformation> parameters,
                                   boolean varargs, String documentation) {

    /**
     * Validates and copies the components.
     */
    public SignatureInformation {
        Objects.requireNonNull(name, "name");
        parameters = List.copyOf(parameters);
    }

    /**
     * Returns the signature as one line, e.g. {@code "substring(int beginIndex, int endIndex) : String"}.
     *
     * @return the display text
     */
    public String label() {
        StringBuilder sb = new StringBuilder(name).append('(');
        for (int i = 0; i < parameters.size(); i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(parameters.get(i).label());
        }
        sb.append(')');
        if (returnType != null) {
            sb.append(" : ").append(returnType);
        }
        return sb.toString();
    }
}
