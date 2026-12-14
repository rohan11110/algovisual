package com.dsaviz.trace;

import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.json.JsonMapper;

/** Shared JSON mapper with conservative parsing limits for untrusted input. */
public final class Json {

    public static final JsonMapper MAPPER = JsonMapper.builder(
                    JsonFactory.builder()
                            .streamReadConstraints(StreamReadConstraints.builder()
                                    .maxNestingDepth(64)
                                    .maxStringLength(1_000_000)
                                    .maxNumberLength(400)
                                    .build())
                            .build())
            .build();

    private Json() {}
}
