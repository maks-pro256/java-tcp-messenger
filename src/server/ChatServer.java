package server;

import common.Protocol;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;

/** Точка входа сервера. Каждый сокет обслуживается отдельным потоком. */
public final class ChatServer {
    /** Журнал запуска и ошибок привязки сокета. */
    private static final Logger LOG = LogManager.getLogger();

    /** Исключает создание экземпляров точки входа. */
    private ChatServer() {
    }

    /**
     * Запускает сервер и создаёт обработчик для каждого принятого соединения.
     * @param args необязательный порт прослушивания
     */
    public static void main(String[] args) {
        try {
            int port = Protocol.parsePort(args);
            ChatState state = new ChatState(System.getenv("CHAT_ALICE_PASSWORD"));
            String configuredAddress = System.getenv("CHAT_BIND_ADDRESS");
            InetAddress address = configuredAddress == null || configuredAddress.isBlank()
                    ? InetAddress.getLoopbackAddress() : InetAddress.getByName(configuredAddress.strip());

            try (ServerSocket server = new ServerSocket(port, 50, address)) {
                LOG.info("Сервер запущен. Адрес {}, порт {}.", address.getHostAddress(), port);
                while (true) {
                    Socket socket = server.accept();
                    Thread handler = new Thread(new ClientSession(socket, state), "client-" + socket.getPort());
                    handler.start();
                }
            }
        } catch (IllegalArgumentException | IOException error) {
            LOG.error("Не удалось запустить сервер: {}", error.getMessage());
            System.exit(1);
        }
    }
}
