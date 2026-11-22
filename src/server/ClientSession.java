package server;

import common.Protocol;
import server.ChatState.CommandException;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;

final class ClientSession implements Runnable {
    private final Socket socket;
    private final ChatState state;
    private BufferedWriter writer;

    ClientSession(Socket socket, ChatState state) {
        this.socket = socket;
        this.state = state;
    }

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

    private void handle(String[] command) throws CommandException, IOException {
        switch (command[0]) {
            case Protocol.REGISTER -> {
                requireFields(command, 3);
                state.register(this, command[1], command[2]);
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
                for (ClientSession recipient : delivery.recipients()) {
                    recipient.deliver(delivery.lobby(), delivery.sender(), command[1]);
                }
            }
            default -> throw new CommandException("UNKNOWN_COMMAND");
        }
    }

    private synchronized void joinAndReply(String lobby) throws CommandException, IOException {
        state.join(this, lobby);
        reply(Protocol.JOINED, lobby);
    }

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

    private synchronized void reply(String... fields) throws IOException {
        Protocol.write(writer, Protocol.encode(fields));
    }

    private static void requireFields(String[] command, int expectedCount) throws CommandException {
        if (command.length != expectedCount) {
            throw new CommandException("BAD_FORMAT");
        }
    }
}
