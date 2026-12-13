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

/** Общее состояние сервера. Изменения сеансов защищены монитором экземпляра. */
final class ChatState {
    /** Допустимый алфавит и длина логина. */
    private static final Pattern LOGIN_PATTERN = Pattern.compile("[a-zA-Z0-9_]{3,24}");
    /** Источник случайной соли для каждой регистрации. */
    private static final SecureRandom RANDOM = new SecureRandom();
    /** Число итераций PBKDF2. */
    private static final int HASH_ITERATIONS = 600_000;

    /** Зарегистрированные учётные записи по логину. */
    private final Map<String, Account> accounts = new HashMap<>();
    /** Активные сеансы по соединению. */
    private final Map<ClientSession, Session> sessions = new HashMap<>();
    /** Правила доступа по имени комнаты. */
    private final Map<String, Lobby> lobbies = Map.of(
            "general", new Lobby(true, Set.of()),
            "private", new Lobby(false, Set.of("alice"))
    );

    /**
     * Создаёт начальную запись alice.
     * @param alicePassword стартовый пароль из окружения
     * @throws IllegalArgumentException при неподходящем пароле
     */
    ChatState(String alicePassword) {
        if (!validPassword(alicePassword)) {
            throw new IllegalArgumentException(
                    "Задайте CHAT_ALICE_PASSWORD длиной от 8 до 128 символов без управляющих знаков.");
        }
        accounts.put("alice", Account.create(alicePassword));
    }

    /**
     * Вычисляет хеш вне блокировки и атомарно занимает свободный логин.
     * @param client соединение пользователя
     * @param login логин пользователя
     * @param password проверяемый пароль
     * @throws CommandException при активном сеансе, занятом имени или неверных полях
     */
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

    /**
     * Проверяет пароль и открывает единственный сеанс для логина.
     * @param client соединение пользователя
     * @param login логин пользователя
     * @param password проверяемый пароль
     * @throws CommandException при неверных данных или повторном входе
     */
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

    /**
     * Отбирает комнаты по правам текущего пользователя.
     * @param client соединение пользователя
     * @return отсортированные имена лобби
     * @throws CommandException если пользователь не вошёл
     */
    synchronized List<String> listLobbies(ClientSession client) throws CommandException {
        Session session = requireSession(client);
        return lobbies.entrySet().stream()
                .filter(entry -> entry.getValue().permits(session.login()))
                .map(Map.Entry::getKey)
                .sorted()
                .toList();
    }

    /**
     * Заменяет текущую комнату только после проверки прав.
     * @param client соединение пользователя
     * @param lobbyName имя запрошенной комнаты
     * @throws CommandException если нет сеанса или доступа
     */
    synchronized void join(ClientSession client, String lobbyName) throws CommandException {
        Session session = requireSession(client);
        requireAccess(session.login(), lobbyName);
        sessions.put(client, new Session(session.login(), lobbyName));
    }

    /**
     * Проверяет права и фиксирует адресатов до начала записи в сокеты.
     * @param client соединение отправителя
     * @param text исходный текст сообщения
     * @return лобби, имя отправителя и снимок списка получателей
     * @throws CommandException если сеанс, права или текст не прошли проверку
     */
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

    /**
     * Проверяет получателя непосредственно перед доставкой.
     * @param client соединение пользователя
     * @param lobby комната сообщения
     * @return истина для активного сеанса в указанной комнате
     */
    synchronized boolean isInLobby(ClientSession client, String lobby) {
        Session session = sessions.get(client);
        return session != null && lobby.equals(session.lobby());
    }

    /**
     * Освобождает логин при закрытии сокета.
     * @param client соединение пользователя
     */
    synchronized void disconnect(ClientSession client) {
        sessions.remove(client);
    }

    /**
     * Находит активный сеанс под блокировкой состояния.
     * @param client соединение пользователя
     * @return сеанс указанного соединения
     * @throws CommandException если вход ещё не выполнен
     */
    private Session requireSession(ClientSession client) throws CommandException {
        Session session = sessions.get(client);
        if (session == null) {
            throw new CommandException("AUTH_REQUIRED");
        }
        return session;
    }

    /**
     * Проверяет возможность регистрации или входа.
     * @param client соединение пользователя
     * @throws CommandException если соединение уже авторизовано
     */
    private void requireLoggedOut(ClientSession client) throws CommandException {
        if (sessions.containsKey(client)) {
            throw new CommandException("ALREADY_LOGGED_IN");
        }
    }

    /**
     * Проверяет существование и доступность комнаты.
     * @param login логин пользователя
     * @param lobbyName имя запрошенной комнаты
     * @throws CommandException если комната отсутствует или закрыта для пользователя
     */
    private void requireAccess(String login, String lobbyName) throws CommandException {
        Lobby lobby = lobbies.get(lobbyName);
        if (lobby == null || !lobby.permits(login)) {
            throw new CommandException("ACCESS_DENIED");
        }
    }

    /**
     * Проверяет длину и состав пароля.
     * @param password проверяемый пароль
     * @return истина для допустимого непустого пароля
     */
    private static boolean validPassword(String password) {
        return password != null && password.length() >= 8 && password.length() <= 128
                && !password.isBlank() && !hasControlCharacters(password);
    }

    /**
     * Проверяет наличие управляющих символов.
     * @param value анализируемая строка
     * @return истина при наличии хотя бы одного такого символа
     */
    private static boolean hasControlCharacters(String value) {
        return value.chars().anyMatch(Character::isISOControl);
    }

    /**
     * Проверочные данные одной учётной записи.
     * @param salt индивидуальная случайная соль
     * @param passwordHash производное значение PBKDF2
     */
    private record Account(byte[] salt, byte[] passwordHash) {
        /**
         * Создаёт запись с новой солью.
         * @param password проверяемый пароль
         * @return данные для последующей аутентификации
         */
        static Account create(String password) {
            byte[] salt = new byte[16];
            RANDOM.nextBytes(salt);
            return new Account(salt, hash(password, salt));
        }

        /**
         * Вычисляет производное значение с сохранённой солью и сравнивает байты.
         * @param password проверяемый пароль
         * @return истина при совпадении
         */
        boolean matches(String password) {
            return MessageDigest.isEqual(passwordHash, hash(password, salt));
        }

        /**
         * Вычисляет PBKDF2 с HMAC-SHA256.
         * @param password проверяемый пароль
         * @param salt соль учётной записи
         * @return 256-битное производное значение
         */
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

    /**
     * Правило входа в комнату.
     * @param open признак общего доступа
     * @param allowedUsers разрешённые логины для закрытой комнаты
     */
    private record Lobby(boolean open, Set<String> allowedUsers) {
        /**
         * Применяет правило входа.
         * @param login логин пользователя
         * @return истина для открытой комнаты или участника списка доступа
         */
        boolean permits(String login) {
            return open || allowedUsers.contains(login);
        }
    }

    /**
     * Состояние авторизованного соединения.
     * @param login логин пользователя
     * @param lobby выбранная комната или null до первого входа в лобби
     */
    private record Session(String login, String lobby) {
    }

    /**
     * Снимок маршрута рассылки.
     * @param lobby комната отправителя
     * @param sender подтверждённый логин
     * @param recipients соединения в комнате на момент отбора
     */
    record Delivery(String lobby, String sender, List<ClientSession> recipients) {
    }

    /** Ожидаемый отказ в выполнении команды с кодом протокола. */
    static final class CommandException extends Exception {
        /** Версия сериализуемого исключения. */
        private static final long serialVersionUID = 1L;

        /**
         * Сохраняет причину отказа для ответа клиенту.
         * @param code код ошибки протокола
         */
        CommandException(String code) {
            super(code);
        }
    }
}
