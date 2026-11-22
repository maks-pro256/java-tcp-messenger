package server;

import common.Protocol;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

final class ChatState {
    private static final Pattern LOGIN_PATTERN = Pattern.compile("[a-zA-Z0-9_]{3,24}");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int HASH_ITERATIONS = 600_000;

    private final Map<String, Account> accounts = new HashMap<>();
    private final Map<ClientSession, Session> sessions = new HashMap<>();
    private final Map<String, Lobby> lobbies = Map.of(
            "general", new Lobby(true, Set.of()),
            "private", new Lobby(false, Set.of("alice"))
    );

    ChatState(String alicePassword) {
        if (!validPassword(alicePassword)) {
            throw new IllegalArgumentException(
                    "Задайте CHAT_ALICE_PASSWORD длиной от 8 до 128 символов без управляющих знаков.");
        }
        accounts.put("alice", Account.create(alicePassword));
    }

    void register(ClientSession client, String login, String password) throws CommandException {
        if (!LOGIN_PATTERN.matcher(login).matches()) {
            throw new CommandException("INVALID_LOGIN");
        }
        if (!validPassword(password)) {
            throw new CommandException("INVALID_PASSWORD");
        }

        synchronized (this) {
            requireLoggedOut(client);
            if (accounts.containsKey(login)) {
                throw new CommandException("LOGIN_TAKEN");
            }
        }

        Account account = Account.create(password);
        synchronized (this) {
            if (accounts.putIfAbsent(login, account) != null) {
                throw new CommandException("LOGIN_TAKEN");
            }
        }
    }

    void login(ClientSession client, String login, String password) throws CommandException {
        Account account;
        synchronized (this) {
            requireLoggedOut(client);
            account = accounts.get(login);
        }
        if (account == null || !validPassword(password) || !account.matches(password)) {
            throw new CommandException("BAD_CREDENTIALS");
        }

        synchronized (this) {
            boolean alreadyOnline = sessions.values().stream().anyMatch(session -> session.login().equals(login));
            if (alreadyOnline) {
                throw new CommandException("USER_ONLINE");
            }
            sessions.put(client, new Session(login, null));
        }
    }

    synchronized List<String> listLobbies(ClientSession client) throws CommandException {
        Session session = requireSession(client);
        return lobbies.entrySet().stream()
                .filter(entry -> entry.getValue().permits(session.login()))
                .map(Map.Entry::getKey)
                .sorted()
                .toList();
    }

    synchronized void join(ClientSession client, String lobbyName) throws CommandException {
        Session session = requireSession(client);
        requireAccess(session.login(), lobbyName);
        sessions.put(client, new Session(session.login(), lobbyName));
    }

    synchronized Delivery prepareMessage(ClientSession client, String text) throws CommandException {
        Session session = requireSession(client);
        String lobby = session.lobby();
        if (lobby == null) {
            throw new CommandException("LOBBY_REQUIRED");
        }
        requireAccess(session.login(), lobby);
        if (text.isBlank() || text.length() > Protocol.MAX_MESSAGE_LENGTH || hasControlCharacters(text)) {
            throw new CommandException("INVALID_MESSAGE");
        }

        List<ClientSession> recipients = sessions.entrySet().stream()
                .filter(entry -> lobby.equals(entry.getValue().lobby()))
                .map(Map.Entry::getKey)
                .toList();
        return new Delivery(lobby, session.login(), recipients);
    }

    synchronized boolean isInLobby(ClientSession client, String lobby) {
        Session session = sessions.get(client);
        return session != null && lobby.equals(session.lobby());
    }

    synchronized void disconnect(ClientSession client) {
        sessions.remove(client);
    }

    private Session requireSession(ClientSession client) throws CommandException {
        Session session = sessions.get(client);
        if (session == null) {
            throw new CommandException("AUTH_REQUIRED");
        }
        return session;
    }

    private void requireLoggedOut(ClientSession client) throws CommandException {
        if (sessions.containsKey(client)) {
            throw new CommandException("ALREADY_LOGGED_IN");
        }
    }

    private void requireAccess(String login, String lobbyName) throws CommandException {
        Lobby lobby = lobbies.get(lobbyName);
        if (lobby == null || !lobby.permits(login)) {
            throw new CommandException("ACCESS_DENIED");
        }
    }

    private static boolean validPassword(String password) {
        return password != null && password.length() >= 8 && password.length() <= 128
                && !password.isBlank() && !hasControlCharacters(password);
    }

    private static boolean hasControlCharacters(String value) {
        return value.chars().anyMatch(Character::isISOControl);
    }

    private record Account(byte[] salt, byte[] passwordHash) {
        static Account create(String password) {
            byte[] salt = new byte[16];
            RANDOM.nextBytes(salt);
            return new Account(salt, hash(password, salt));
        }

        boolean matches(String password) {
            return MessageDigest.isEqual(passwordHash, hash(password, salt));
        }

        private static byte[] hash(String password, byte[] salt) {
            char[] characters = password.toCharArray();
            PBEKeySpec spec = new PBEKeySpec(characters, salt, HASH_ITERATIONS, 256);
            Arrays.fill(characters, '\0');
            try {
                return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            } catch (GeneralSecurityException error) {
                throw new IllegalStateException("Не удалось вычислить хеш пароля.", error);
            } finally {
                spec.clearPassword();
            }
        }
    }

    private record Lobby(boolean open, Set<String> allowedUsers) {
        boolean permits(String login) {
            return open || allowedUsers.contains(login);
        }
    }

    private record Session(String login, String lobby) {
    }

    record Delivery(String lobby, String sender, List<ClientSession> recipients) {
    }

    static final class CommandException extends Exception {
        private static final long serialVersionUID = 1L;

        CommandException(String code) {
            super(code);
        }
    }
}
