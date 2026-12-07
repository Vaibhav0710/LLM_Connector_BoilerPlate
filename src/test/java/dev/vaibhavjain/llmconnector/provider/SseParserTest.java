package dev.vaibhavjain.llmconnector.provider;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class SseParserTest {

    private static List<String> dataOf(String stream) throws IOException {
        List<String> data = new ArrayList<>();
        SseParser.forEachData(new BufferedReader(new StringReader(stream)), () -> { }, data::add);
        return data;
    }

    @Test
    void yieldsTheDataOfEachEvent() throws IOException {
        assertThat(dataOf("data: {\"a\":1}\n\ndata: {\"b\":2}\n\n")).containsExactly("{\"a\":1}", "{\"b\":2}");
    }

    @Test
    void ignoresEventNamesIdsAndComments() throws IOException {
        assertThat(dataOf(": ping\nevent: message_start\nid: 7\ndata: {\"type\":\"message_start\"}\n\n"))
                .containsExactly("{\"type\":\"message_start\"}");
    }

    @Test
    void joinsMultiLineDataWithNewlines() throws IOException {
        assertThat(dataOf("data: first\ndata: second\n\n")).containsExactly("first\nsecond");
    }

    @Test
    void acceptsDataWithoutASpaceAndCarriageReturnLineEnds() throws IOException {
        assertThat(dataOf("data:[DONE]\r\n\r\n")).containsExactly("[DONE]");
    }

    @Test
    void yieldsALastEventThatHasNoBlankLineAfterIt() throws IOException {
        assertThat(dataOf("data: one\n\ndata: two")).containsExactly("one", "two");
    }

    @Test
    void skipsEventsWithoutData() throws IOException {
        assertThat(dataOf("event: ping\n\n\n")).isEmpty();
    }

    @Test
    void reportsEveryLineIncludingCommentsSoTheIdleTimerSeesKeepAlives() throws IOException {
        int[] lines = {0};

        SseParser.forEachData(new BufferedReader(new StringReader(": OPENROUTER PROCESSING\n\n: ping\n\ndata: x\n\n")),
                () -> lines[0]++, data -> { });

        assertThat(lines[0]).isEqualTo(6);
    }
}
