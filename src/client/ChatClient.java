package client;

import common.Protocol;

import javafx.application.Application;
import javafx.application.Platform;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Сетевой клиент с последовательной отправкой и независимым чтением событий. */
public final class ChatClient implements AutoCloseable {
    /** Имя или адрес сервера. */
    private final String host;
    /** Порт назначения. */
    private final int port;
    /** Получатель событий в потоке JavaFX. */
    private final Listener listener;
    /** Сокет текущей попытки подключения. */
    private final Socket socket = new Socket();
    /** Очередь установки соединения и отправки команд. */
    private final ExecutorService sender = Executors.newSingleThreadExecutor(task -> daemon(task, "chat-sender"));
    /** Выходной поток после подключения. */
    private BufferedWriter writer;
    /** Признак завершения работы сетевого клиента. */
    private boolean closed;

    /**
     * Создаёт клиент для одного соединения.
     * @param host адрес сервера
     * @param port порт назначения
     * @param listener обработчик событий сети
     */
    ChatClient(String host, int port, Listener listener) {
        this.host = host;
        this.port = port;
        this.listener = listener;
    }

    /**
     * Запускает графическое приложение.
     * @param args необязательный номер порта
     */
    public static void main(String[] args) {
        Application.launch(ChatWindow.class, args);
    }

    /** Открывает сокет в очереди отправки и запускает независимый поток чтения. */
    void connect() {
        submit(() -> {
            try {
                socket.connect(new InetSocketAddress(host, port), 3000);
                BufferedReader reader = new BufferedReader(
                        new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                writer = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));

                Platform.runLater(() -> listener.onConnected(this));
                daemon(() -> receive(reader), "chat-reader").start();
            } catch (IOException error) {
                disconnect("Не удалось подключиться к " + host + " на порту " + port + ".");
            }
        });
    }

    /**
     * Проверяет поля в вызывающем потоке и ставит запись в очередь.
     * @param fields команда и аргументы
     * @throws IllegalArgumentException если поля нельзя закодировать
     */
    void send(String... fields) {
        String line = Protocol.encode(fields);
        submit(() -> {
            try {
                Protocol.write(writer, line);
            } catch (IOException error) {
                disconnect("Не удалось отправить команду. Соединение закрыто.");
            }
        });
    }

    /**
     * Передаёт полученные кадры слушателю в порядке чтения.
     * @param reader входной поток сокета
     */
    private void receive(BufferedReader reader) {
        try {
            String[] received;
            while ((received = Protocol.read(reader)) != null) {
                String[] response = received;
                Platform.runLater(() -> listener.onResponse(this, response));
            }
            disconnect("Сервер закрыл соединение.");
        } catch (IOException error) {
            disconnect("Соединение с сервером прервано.");
        }
    }

    /**
     * Ставит задачу в очередь, пока клиент открыт.
     * @param task операция подключения или записи
     */
    private synchronized void submit(Runnable task) {
        if (!closed) {
            sender.execute(task);
        }
    }

    /**
     * Закрывает соединение и однократно уведомляет окно о сбое.
     * @param message описание причины отключения
     */
    private synchronized void disconnect(String message) {
        if (!closed) {
            close();
            Platform.runLater(() -> listener.onDisconnected(this, message));
        }
    }

    /** Закрывает сокет и отменяет ожидающие отправки. Допускает повторный вызов. */
    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        try {
            socket.close();
        } catch (IOException ignored) {
        }
        sender.shutdownNow();
    }

    /**
     * Подготавливает фоновый поток, не удерживающий JVM при выходе.
     * @param task выполняемая работа
     * @param name диагностическое имя
     * @return созданный, но ещё не запущенный поток
     */
    private static Thread daemon(Runnable task, String name) {
        Thread thread = new Thread(task, name);
        thread.setDaemon(true);
        return thread;
    }

    /** События соединения, доставляемые в потоке JavaFX. */
    interface Listener {
        /**
         * Сообщает о готовности к отправке.
         * @param client источник события
         */
        void onConnected(ChatClient client);

        /**
         * Передаёт один кадр сервера.
         * @param client источник события
         * @param response тип ответа и поля
         */
        void onResponse(ChatClient client, String[] response);

        /**
         * Сообщает об ошибке сети.
         * @param client источник события
         * @param message причина отключения
         */
        void onDisconnected(ChatClient client, String message);
    }
}
