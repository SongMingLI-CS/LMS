package com.npu.lms.dto;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import java.util.List;

/** Ordered selection from the record list. The authenticated principal determines the maximum scope. */
public record RecordExportRequest(
        @JsonDeserialize(contentUsing = NonNegativeLongDeserializer.class) List<Long> recordIds,
        Boolean mineOnly) {
}
