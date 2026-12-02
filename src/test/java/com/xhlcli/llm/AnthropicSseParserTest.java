package com.xhlcli.llm;

import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.ResponseBody;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AnthropicSseParserTest {
    private static final String DELTA = """
            event: content_block_delta
            data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"摘要文本"}}

            """;
    private static final String STOP = """
            event: message_stop
            data: {"type":"message_stop"}

            """;

    @Test
    void onlyMessageStopMarksTextAsComplete() throws Exception {
        var parser = new AnthropicSseParser(new ObjectMapper());
        try (var partialBody = ResponseBody.create(DELTA, null);
             var completeBody = ResponseBody.create(DELTA + STOP, null)) {
            var partial = parser.parse(partialBody, delta -> {}, new CancellationToken());
            var complete = parser.parse(completeBody, delta -> {}, new CancellationToken());

            assertEquals("摘要文本", partial.content());
            assertEquals(partial.content(), complete.content());
            assertFalse(partial.complete());
            assertTrue(complete.complete());
        }
    }
}
