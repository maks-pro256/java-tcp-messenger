package client;

import common.Protocol;

import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class ChatClient implements AutoCloseable {
    private final String host;
    private final int port;
    private final Listener listener;
    private final Socket socket = new Socket();
    private final ExecutorService sender = Executors.newSingleThreadExecutor(task -> daemon(task, "chat-sender"));
    private BufferedWriter writer;
    private boolean closed;

    ChatClient(String host, int port, Listener listener) {
        this.host = host;
        this.port = port;
        this.listener = listener;
    }

    public static void main(String[] args) {
        int port;
        try {
            port = Protocol.parsePort(args);
        } catch (IllegalArgumentException error) {
            SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(null, error.getMessage(),
                    "Параметры запуска", JOptionPane.ERROR_MESSAGE));
            return;
        }

        String configuredHost = System.getenv("CHAT_SERVER_HOST");
        String host = configuredHost == null || configuredHost.isBlank()
                ? InetAddress.getLoopbackAddress().getHostAddress() : configuredHost.strip();
        DisplayScale displayScale = DisplayScale.detect();
        SwingUtilities.invokeLater(() -> {
            ChatWindow window = new ChatWindow(host, port, displayScale);
            window.setVisible(true);
            window.connect();
        });
    }

    void connect() {
        submit(() -> {
            try {
                socket.connect(new InetSocketAddress(host, port), 3000);
                BufferedReader reader = new BufferedReader(
                        new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                writer = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));

                SwingUtilities.invokeLater(() -> listener.onConnected(this));
                daemon(() -> receive(reader), "chat-reader").start();
            } catch (IOException error) {
                disconnect("Не удалось подключиться к " + host + " на порту " + port + ".");
            }
        });
    }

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

    private void receive(BufferedReader reader) {
        try {
            String[] received;
            while ((received = Protocol.read(reader)) != null) {
                String[] response = received;
                SwingUtilities.invokeLater(() -> listener.onResponse(this, response));
            }
            disconnect("Сервер закрыл соединение.");
        } catch (IOException error) {
            disconnect("Соединение с сервером прервано.");
        }
    }

    private synchronized void submit(Runnable task) {
        if (!closed) {
            sender.execute(task);
        }
    }

    private synchronized void disconnect(String message) {
        if (!closed) {
            close();
            SwingUtilities.invokeLater(() -> listener.onDisconnected(this, message));
        }
    }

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

    private static Thread daemon(Runnable task, String name) {
        Thread thread = new Thread(task, name);
        thread.setDaemon(true);
        return thread;
    }

    interface Listener {
        void onConnected(ChatClient client);

        void onResponse(ChatClient client, String[] response);

        void onDisconnected(ChatClient client, String message);
    }
}
