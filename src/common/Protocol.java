package common;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;

public final class Protocol {
    public static final String REGISTER = "REGISTER";
    public static final String LOGIN = "LOGIN";
    public static final String LIST = "LIST";
    public static final String JOIN = "JOIN";
    public static final String SEND = "SEND";

    public static final String REGISTERED = "REGISTERED";
    public static final String LOGGED_IN = "LOGGED_IN";
    public static final String LOBBIES = "LOBBIES";
    public static final String JOINED = "JOINED";
    public static final String MESSAGE = "MESSAGE";
    public static final String ERROR = "ERROR";

    public static final int MAX_MESSAGE_LENGTH = 500;
    private static final int MAX_LINE_LENGTH = 2048;
    private static final int DEFAULT_PORT = 5000;

    private Protocol() {
    }

    public static int parsePort(String[] args) {
        if (args.length == 0) {
            return DEFAULT_PORT;
        }
        if (args.length != 1) {
            throw new IllegalArgumentException("Укажите один аргумент — номер порта.");
        }
        try {
            int port = Integer.parseInt(args[0]);
            if (port >= 1 && port <= 65535) {
                return port;
            }
        } catch (NumberFormatException ignored) {
        }
        throw new IllegalArgumentException("Порт должен быть числом от 1 до 65535.");
    }

    public static String encode(String... fields) {
        for (String field : fields) {
            if (field.indexOf('\n') >= 0 || field.indexOf('\r') >= 0 || field.indexOf('\t') >= 0) {
                throw new IllegalArgumentException("Уберите из поля табуляцию и переносы строк.");
            }
        }
        String line = String.join("\t", fields);
        if (line.length() > MAX_LINE_LENGTH) {
            throw new IllegalArgumentException("Команда слишком длинная.");
        }
        return line;
    }

    public static void write(BufferedWriter writer, String line) throws IOException {
        writer.write(line);
        writer.write('\n');
        writer.flush();
    }

    public static String[] read(BufferedReader reader) throws IOException {
        StringBuilder line = new StringBuilder();
        int symbol;
        while ((symbol = reader.read()) != -1) {
            if (symbol == '\n') {
                return line.toString().split("\t", -1);
            }
            if (line.length() == MAX_LINE_LENGTH) {
                throw new LineTooLongException();
            }
            line.append((char) symbol);
        }
        return null;
    }

    public static final class LineTooLongException extends IOException {
        private static final long serialVersionUID = 1L;
    }
}
