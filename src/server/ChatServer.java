package server;

import common.Protocol;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;

public final class ChatServer {
    private ChatServer() {
    }

    public static void main(String[] args) {
        try {
            int port = Protocol.parsePort(args);
            ChatState state = new ChatState(System.getenv("CHAT_ALICE_PASSWORD"));
            String configuredAddress = System.getenv("CHAT_BIND_ADDRESS");
            InetAddress address = configuredAddress == null || configuredAddress.isBlank()
                    ? InetAddress.getLoopbackAddress() : InetAddress.getByName(configuredAddress.strip());

            try (ServerSocket server = new ServerSocket(port, 50, address)) {
                System.out.printf("Сервер запущен. Адрес %s, порт %d.%n", address.getHostAddress(), port);
                while (true) {
                    Socket socket = server.accept();
                    Thread handler = new Thread(new ClientSession(socket, state), "client-" + socket.getPort());
                    handler.start();
                }
            }
        } catch (IllegalArgumentException | IOException error) {
            System.err.println("Не удалось запустить сервер: " + error.getMessage());
            System.exit(1);
        }
    }
}
