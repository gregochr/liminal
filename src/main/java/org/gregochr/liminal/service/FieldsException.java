package org.gregochr.liminal.service;

import java.util.LinkedHashMap;
import java.util.Map;

/** A request refused because of particular fields; answered with 400 and a sentence for each. */
public class FieldsException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final transient Map<String, String> fields;

    /**
     * A refusal.
     *
     * @param fields from the JSON name of a field to a sentence about it
     */
    public FieldsException(Map<String, String> fields) {
        super("Please check what you entered.");
        this.fields = new LinkedHashMap<>(fields);
    }

    /** From the JSON name of a field to a sentence about it. */
    public Map<String, String> fields() {
        return new LinkedHashMap<>(fields);
    }
}
