package net.tessel.laf.components.code.autocompletion;

import java.util.List;

/**
 * The result of a signature-help request.
 *
 * @param signatures      the overloads, in display order
 * @param activeSignature index of the overload to show first
 * @param activeParameter index of the parameter the caret is in
 */
public record SignatureHelp(List<SignatureInformation> signatures, int activeSignature, int activeParameter) {

    /**
     * Copies the list and clamps the indexes.
     */
    public SignatureHelp {
        signatures = List.copyOf(signatures);
        activeSignature = signatures.isEmpty() ? 0 : Math.max(0, Math.min(activeSignature, signatures.size() - 1));
        activeParameter = Math.max(0, activeParameter);
    }
}
