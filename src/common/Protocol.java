package common;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;

/** Кодирование команд и чтение ограниченных по длине кадров TCP. */
public final class Protocol {
    /** Запрос на создание аккаунта. */
    public static final String REGISTER = "REGISTER";
    /** Запрос на вход. */
    public static final String LOGIN = "LOGIN";
    /** Запрос доступных лобби. */
    public static final String LIST = "LIST";
    /** Запрос на смену лобби. */
    public static final String JOIN = "JOIN";
    /** Передача текста в текущую комнату. */
    public static final String SEND = "SEND";

    /** Подтверждение регистрации. */
    public static final String REGISTERED = "REGISTERED";
    /** Подтверждение входа с именем пользователя. */
    public static final String LOGGED_IN = "LOGGED_IN";
    /** Перечень доступных комнат. */
    public static final String LOBBIES = "LOBBIES";
    /** Подтверждение выбора комнаты. */
    public static final String JOINED = "JOINED";
    /** Событие доставки текста. */
    public static final String MESSAGE = "MESSAGE";
    /** Отказ с кодом причины. */
    public static final String ERROR = "ERROR";

    /** Предельная длина текста в единицах UTF-16. */
    public static final int MAX_MESSAGE_LENGTH = 500;
    /** Предел длины кадра без завершающего LF. */
    private static final int MAX_LINE_LENGTH = 2048;
    /** Порт при запуске без аргументов. */
    private static final int DEFAULT_PORT = 5000;

    /** Исключает создание экземпляров класса протокола. */
    private Protocol() {
    }

    /**
     * Разбирает необязательный номер порта.
     * @param args аргументы точки входа
     * @return порт от 1 до 65535 или порт по умолчанию
     * @throws IllegalArgumentException при лишних аргументах или неверном порте
     */
    public static int parsePort(String[] args) {
        if (args.length == 0) {
            /** Порт при запуске без аргументов. */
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

    /**
     * Соединяет проверенные поля символом табуляции.
     * @param fields команда и её аргументы
     * @return строка без завершающего LF
     * @throws IllegalArgumentException при недопустимом разделителе или превышении лимита
     */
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

    /**
     * Дописывает LF и сбрасывает буфер сразу после кадра.
     * @param writer выходной поток соединения
     * @param line результат кодирования полей
     * @throws IOException при сбое записи
     */
    public static void write(BufferedWriter writer, String line) throws IOException {
        writer.write(line);
        writer.write('\n');
        writer.flush();
    }

    /**
     * Читает одну строку до LF, сохраняя пустые поля.
     * @param reader входящий символьный поток
     * @return поля команды или null при закрытии до конца строки
     * @throws LineTooLongException при превышении 2048 единиц UTF-16
     * @throws IOException при ошибке чтения
     */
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

    /** Прерывает чтение при превышении лимита кадра. */
    public static final class LineTooLongException extends IOException {
        /** Версия сериализуемого исключения. */
        private static final long serialVersionUID = 1L;

        /** Сообщает о превышении лимита без сохранения содержимого кадра. */
        public LineTooLongException() {
        }
    }
}
