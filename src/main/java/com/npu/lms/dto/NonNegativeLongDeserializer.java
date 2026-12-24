package com.npu.lms.dto;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.exc.InvalidFormatException;

import java.io.IOException;

/** Reject floating-point and out-of-range identifiers instead of rounding them to an existing revision. */
public final class NonNegativeLongDeserializer extends JsonDeserializer<Long> {
    @Override
    public Long deserialize(JsonParser parser, DeserializationContext context) throws IOException {
        if (parser.hasToken(JsonToken.VALUE_NUMBER_INT) || parser.hasToken(JsonToken.VALUE_STRING)) {
            try {
                long value = Long.parseLong(parser.getText().strip());
                if (value >= 0) return value;
            } catch (NumberFormatException ignored) {
                // Report the field contract without including the submitted value.
            }
        }
        throw InvalidFormatException.from(parser, "编号及版本必须是非负整数", null, Long.class);
    }
}
