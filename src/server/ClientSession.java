package server;

import common.Protocol;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import server.ChatState.CommandException;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** Обрабатывает команды одного соединения и сериализует запись ответов. */
final class ClientSession implements Runnable {
    /** Журнал событий без паролей и текста сообщений. */
    private static final Logger LOG = LogManager.getLogger();

    /** Соединение с одним клиентом. */
    private final Socket socket;
    /** Общее состояние подключённых пользователей. */
    private final ChatState state;
    /** Буфер ответов текущего соединения. */
    private BufferedWriter writer;

    /**
     * Связывает новое соединение с сервером.
     * @param socket принятый сокет
     * @param state общее состояние сервера
     */
    ClientSession(Socket socket, ChatState state) {
        this.socket = socket;
        this.state = state;
    }

    /** Обрабатывает команды до конца потока и удаляет сеанс при отключении. */
    @Override
    public void run() {
        try (socket) {
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            writer = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));

            try {
                String[] command;
                while ((command = Protocol.read(reader)) != null) {
                    try {
                        handle(command);
                    } catch (CommandException error) {
                        LOG.warn("Отказ: {}", error.getMessage());
                        reply(Protocol.ERROR, error.getMessage());
                    }
                }
            } catch (Protocol.LineTooLongException error) {
                reply(Protocol.ERROR, "LINE_TOO_LONG");
            }
        } catch (IOException ignored) {
            // Клиент мог закрыть окно во время записи или потерять соединение.
        } finally {
            state.disconnect(this);
        }
    }

    /**
     * Проверяет структуру запроса и передаёт его соответствующему обработчику.
     * @param command тип запроса и его поля
     * @throws CommandException при отказе в операции
     * @throws IOException при ошибке ответа
     */
    private void handle(String[] command) throws CommandException, IOException {
        switch (command[0]) {
            case Protocol.REGISTER -> {
                requireFields(command, 3);
                state.register(this, command[1], command[2]);
                LOG.info("REGISTERED");
                reply(Protocol.REGISTERED);
            }
            case Protocol.LOGIN -> {
                requireFields(command, 3);
                state.login(this, command[1], command[2]);
                reply(Protocol.LOGGED_IN, command[1]);
            }
            case Protocol.LIST -> {
                requireFields(command, 1);
                List<String> lobbies = state.listLobbies(this);
                String[] response = new String[lobbies.size() + 1];
                response[0] = Protocol.LOBBIES;
                for (int index = 0; index < lobbies.size(); index++) {
                    response[index + 1] = lobbies.get(index);
                }
                reply(response);
            }
            case Protocol.JOIN -> {
                requireFields(command, 2);
                joinAndReply(command[1]);
            }
            case Protocol.SEND -> {
                requireFields(command, 2);
                ChatState.Delivery delivery = state.prepareMessage(this, command[1]);
                LOG.info("SEND {} | адресатов: {}", delivery.lobby(), delivery.recipients().size());
                for (ClientSession recipient : delivery.recipients()) {
                    recipient.deliver(delivery.lobby(), delivery.sender(), command[1]);
                }
            }
            default -> throw new CommandException("UNKNOWN_COMMAND");
        }
    }

    /**
     * Подтверждает переход до отправки событий новой комнаты.
     * @param lobby выбранная комната
     * @throws CommandException при отсутствии сеанса или прав
     * @throws IOException при ошибке подтверждения
     */
    private synchronized void joinAndReply(String lobby) throws CommandException, IOException {
        state.join(this, lobby);
        LOG.info("JOINED {}", lobby);
        reply(Protocol.JOINED, lobby);
    }

    /**
     * Повторно проверяет комнату адресата и отправляет событие или отключает потерянный сокет.
     * @param lobby комната на момент формирования списка
     * @param sender логин отправителя
     * @param text принятое сообщение
     */
    private synchronized void deliver(String lobby, String sender, String text) {
        if (!state.isInLobby(this, lobby)) {
            return;
        }
        try {
            reply(Protocol.MESSAGE, lobby, sender, text);
        } catch (IOException ignored) {
            state.disconnect(this);
            try {
                socket.close();
            } catch (IOException ignoredClose) {
            }
        }
    }

    /**
     * Записывает кадр целиком под блокировкой соединения.
     * @param fields поля ответа или события
     * @throws IOException при сбое записи
     */
    private synchronized void reply(String... fields) throws IOException {
        Protocol.write(writer, Protocol.encode(fields));
    }

    /**
     * Проверяет число полей вместе с командой.
     * @param command разобранный кадр
     * @param expectedCount ожидаемое количество полей
     * @throws CommandException при несовпадении числа полей
     */
    private static void requireFields(String[] command, int expectedCount) throws CommandException {
        if (command.length != expectedCount) {
            throw new CommandException("BAD_FORMAT");
        }
    }
}
