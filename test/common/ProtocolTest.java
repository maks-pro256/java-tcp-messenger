package common;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;

import static org.junit.jupiter.api.Assertions.*;

/** Проверки кодирования, разбора команд и параметров запуска. */
class ProtocolTest {
    /**
     * Отклоняет недопустимый порт.
     * @param input аргумент запуска
     */
    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "65536", "abc"})
    void rejectsInvalidPort(String input) {
        assertThrows(IllegalArgumentException.class, () -> Protocol.parsePort(new String[]{input}));
    }

    /** Проверяет порт по умолчанию и обе границы диапазона. */
    @Test
    void acceptsDefaultAndBoundaryPorts() {
        assertEquals(5000, Protocol.parsePort(new String[0]));
        for (int port : new int[]{1, 65535}) {
            assertEquals(port, Protocol.parsePort(new String[]{String.valueOf(port)}));
        }
    }

    /**
     * Исключает разделители внутри поля.
     * @param text строка с управляющим символом
     */
    @ParameterizedTest
    @ValueSource(strings = {"a\tb", "a\rb", "a\nb"})
    void rejectsEmbeddedSeparators(String text) {
        assertThrows(IllegalArgumentException.class, () -> Protocol.encode("SEND", text));
    }

    /**
     * Отличает пустой аргумент от незавершённой строки.
     * @throws IOException при сбое чтения
     */
    @Test
    void keepsEmptyFieldsAndDiscardsIncompleteFrame() throws IOException {
        var reader = new BufferedReader(new StringReader("SEND\t\nLOGIN\tbob"));
        assertArrayEquals(new String[]{"SEND", ""}, Protocol.read(reader));
        assertNull(Protocol.read(reader));
    }

    /**
     * Проверяет лимит длины входящих и исходящих кадров.
     * @throws IOException при сбое чтения
     */
    @Test
    void enforcesFrameLimitInBothDirections() throws IOException {
        String max = "я".repeat(2048);
        var reader = new BufferedReader(new StringReader(max + "\n" + max + "я\n"));
        assertEquals(max, Protocol.read(reader)[0]);
        assertThrows(Protocol.LineTooLongException.class, () -> Protocol.read(reader));
        assertThrows(IllegalArgumentException.class, () -> Protocol.encode(max + "я"));
    }
}
