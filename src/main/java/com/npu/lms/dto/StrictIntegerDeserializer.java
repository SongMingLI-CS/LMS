package com.npu.lms.dto;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.exc.InvalidFormatException;

import java.io.IOException;

/** Jackson 默认会截断浮点数。兼容旧表单中的整数字符串，拒绝小数和超范围值。 */
public final class StrictIntegerDeserializer extends JsonDeserializer<Integer> {
    @Override
    public Integer deserialize(JsonParser parser, DeserializationContext context) throws IOException {
        if (parser.hasToken(JsonToken.VALUE_NUMBER_INT)) {
            return parser.getIntValue();
        }
        if (parser.hasToken(JsonToken.VALUE_STRING)) {
            try {
                return Integer.valueOf(parser.getText().strip());
            } catch (NumberFormatException ignored) {
                // 统一使用不包含输入值的错误。
            }
        }
        throw InvalidFormatException.from(parser, "数量必须为整数", null, Integer.class);
    }
}
