package client;

import common.Protocol;

import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.Arrays;

final class ChatWindow extends JFrame implements ChatClient.Listener {
    private static final long serialVersionUID = 1L;
    private static final String AUTH_SCREEN = "auth";
    private static final String CHAT_SCREEN = "chat";

    private final int port;
    private final CardLayout screens = new CardLayout();
    private final JPanel content = new JPanel(screens);
    private final JLabel status = new JLabel(" ");

    private final JTextField loginField = new JTextField(20);
    private final JPasswordField passwordField = new JPasswordField(20);
    private final JButton loginButton = new JButton("Войти");
    private final JButton registerButton = new JButton("Зарегистрироваться");
    private final JButton connectButton = new JButton("Подключиться");

    private final DefaultListModel<String> lobbies = new DefaultListModel<>();
    private final JList<String> lobbyList = new JList<>(lobbies);
    private final JButton joinButton = new JButton("Открыть лобби");
    private final JButton logoutButton = new JButton("Выйти из аккаунта");
    private final JLabel roomTitle = new JLabel("Выберите лобби");
    private final JTextArea chatLog = new JTextArea();
    private final JTextField messageField = new JTextField();
    private final JButton sendButton = new JButton("Отправить");

    private ChatClient client;
    private boolean connected;
    private boolean waitingForReply;
    private String login;
    private String activeLobby;

    ChatWindow(int port) {
        super("Мессенджер");
        this.port = port;
        content.add(createAuthPanel(), AUTH_SCREEN);
        content.add(createChatPanel(), CHAT_SCREEN);

        JPanel root = new JPanel(new BorderLayout(0, 12));
        root.setBorder(BorderFactory.createEmptyBorder(16, 16, 16, 16));
        root.add(content, BorderLayout.CENTER);
        root.add(status, BorderLayout.SOUTH);
        setContentPane(root);

        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setMinimumSize(new Dimension(570, 360));
        setSize(720, 480);
        setLocationByPlatform(true);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosed(WindowEvent event) {
                if (client != null) {
                    client.close();
                }
            }
        });

        loginButton.addActionListener(event -> authenticate(Protocol.LOGIN));
        registerButton.addActionListener(event -> authenticate(Protocol.REGISTER));
        passwordField.addActionListener(event -> loginButton.doClick());
        connectButton.addActionListener(event -> connect());
        joinButton.addActionListener(event -> request(Protocol.JOIN, lobbyList.getSelectedValue()));
        lobbyList.addListSelectionListener(event -> updateControls());
        sendButton.addActionListener(event -> sendMessage());
        messageField.addActionListener(event -> sendButton.doClick());
        logoutButton.addActionListener(event -> {
            client.close();
            resetSession();
            connect();
        });
        updateControls();
    }

    private JPanel createAuthPanel() {
        JLabel loginLabel = new JLabel("Логин");
        loginLabel.setLabelFor(loginField);
        JLabel passwordLabel = new JLabel("Пароль");
        passwordLabel.setLabelFor(passwordField);

        JPanel fields = new JPanel(new GridLayout(2, 2, 10, 10));
        fields.add(loginLabel);
        fields.add(loginField);
        fields.add(passwordLabel);
        fields.add(passwordField);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        buttons.add(loginButton);
        buttons.add(registerButton);
        buttons.add(connectButton);

        JPanel form = new JPanel(new BorderLayout(0, 12));
        form.add(fields, BorderLayout.CENTER);
        form.add(buttons, BorderLayout.SOUTH);
        JPanel panel = new JPanel(new FlowLayout(FlowLayout.CENTER, 0, 48));
        panel.add(form);
        return panel;
    }

    private JPanel createChatPanel() {
        lobbyList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        JScrollPane lobbyScroll = new JScrollPane(lobbyList);
        lobbyScroll.setPreferredSize(new Dimension(170, 200));

        JPanel roomButtons = new JPanel(new GridLayout(2, 1, 0, 6));
        roomButtons.add(joinButton);
        roomButtons.add(logoutButton);
        JLabel lobbyLabel = new JLabel("Доступные лобби");
        lobbyLabel.setLabelFor(lobbyList);
        JPanel lobbyPanel = new JPanel(new BorderLayout(0, 8));
        lobbyPanel.add(lobbyLabel, BorderLayout.NORTH);
        lobbyPanel.add(lobbyScroll, BorderLayout.CENTER);
        lobbyPanel.add(roomButtons, BorderLayout.SOUTH);

        chatLog.setEditable(false);
        chatLog.setLineWrap(true);
        chatLog.setWrapStyleWord(true);
        messageField.getAccessibleContext().setAccessibleName("Текст сообщения");
        JPanel composer = new JPanel(new BorderLayout(8, 0));
        composer.add(messageField, BorderLayout.CENTER);
        composer.add(sendButton, BorderLayout.EAST);

        JPanel conversation = new JPanel(new BorderLayout(0, 8));
        conversation.add(roomTitle, BorderLayout.NORTH);
        conversation.add(new JScrollPane(chatLog), BorderLayout.CENTER);
        conversation.add(composer, BorderLayout.SOUTH);

        JPanel panel = new JPanel(new BorderLayout(16, 0));
        panel.add(lobbyPanel, BorderLayout.WEST);
        panel.add(conversation, BorderLayout.CENTER);
        return panel;
    }

    void connect() {
        if (client == null) {
            status.setText("Подключение к серверу…");
            client = new ChatClient(port, this);
            updateControls();
            client.connect();
        }
    }

    private void authenticate(String command) {
        char[] password = passwordField.getPassword();
        try {
            request(command, loginField.getText().strip(), new String(password));
        } finally {
            Arrays.fill(password, '\0');
            passwordField.setText("");
        }
    }

    private void sendMessage() {
        String text = messageField.getText();
        if (text.isBlank() || text.length() > Protocol.MAX_MESSAGE_LENGTH) {
            status.setText(errorText("INVALID_MESSAGE"));
            return;
        }
        request(Protocol.SEND, text);
    }

    private void request(String... fields) {
        if (!connected || waitingForReply) {
            return;
        }
        try {
            client.send(fields);
            waitingForReply = true;
            status.setText("Ожидание ответа…");
            updateControls();
        } catch (IllegalArgumentException error) {
            status.setText(error.getMessage());
        }
    }

    @Override
    public void onConnected(ChatClient source) {
        if (source == client) {
            connected = true;
            status.setText("Сервер подключён.");
            updateControls();
            loginField.requestFocusInWindow();
        }
    }

    @Override
    public void onResponse(ChatClient source, String[] response) {
        if (source != client) {
            return;
        }
        if (Protocol.MESSAGE.equals(response[0])) {
            if (response.length == 4 && response[1].equals(activeLobby)) {
                chatLog.append(response[2] + ": " + response[3] + "\n");
                chatLog.setCaretPosition(chatLog.getDocument().getLength());
                if (response[2].equals(login)) {
                    waitingForReply = false;
                    messageField.setText("");
                    status.setText(" ");
                    updateControls();
                    messageField.requestFocusInWindow();
                }
            }
            return;
        }

        waitingForReply = false;
        switch (response[0]) {
            case Protocol.REGISTERED -> status.setText("Аккаунт создан. Теперь войдите.");
            case Protocol.LOGGED_IN -> {
                login = response[1];
                setTitle("Мессенджер — " + login);
                screens.show(content, CHAT_SCREEN);
                request(Protocol.LIST);
            }
            case Protocol.LOBBIES -> {
                lobbies.clear();
                for (int index = 1; index < response.length; index++) {
                    lobbies.addElement(response[index]);
                }
                status.setText("Выберите лобби, чтобы начать переписку.");
            }
            case Protocol.JOINED -> openLobby(response[1]);
            case Protocol.ERROR -> status.setText(errorText(response[1]));
            default -> status.setText("Сервер прислал неизвестный ответ.");
        }
        updateControls();
        if (Protocol.REGISTERED.equals(response[0])) {
            passwordField.requestFocusInWindow();
        } else if (Protocol.JOINED.equals(response[0])) {
            messageField.requestFocusInWindow();
        }
    }

    private void openLobby(String lobby) {
        if (!lobby.equals(activeLobby)) {
            chatLog.setText("");
            messageField.setText("");
        }
        activeLobby = lobby;
        roomTitle.setText("Лобби " + lobby);
        status.setText(" ");
    }

    @Override
    public void onDisconnected(ChatClient source, String message) {
        if (source == client) {
            resetSession();
            status.setText(message);
        }
    }

    private void resetSession() {
        client = null;
        connected = false;
        waitingForReply = false;
        login = null;
        activeLobby = null;
        setTitle("Мессенджер");
        lobbies.clear();
        roomTitle.setText("Выберите лобби");
        chatLog.setText("");
        messageField.setText("");
        passwordField.setText("");
        screens.show(content, AUTH_SCREEN);
        updateControls();
    }

    private void updateControls() {
        boolean ready = connected && !waitingForReply;
        boolean canAuthenticate = ready && login == null;
        loginButton.setEnabled(canAuthenticate);
        registerButton.setEnabled(canAuthenticate);
        loginField.setEnabled(canAuthenticate);
        passwordField.setEnabled(canAuthenticate);
        connectButton.setEnabled(client == null);
        joinButton.setEnabled(ready && lobbyList.getSelectedValue() != null);
        logoutButton.setEnabled(connected && login != null);
        messageField.setEnabled(ready && activeLobby != null);
        sendButton.setEnabled(messageField.isEnabled());
    }

    private static String errorText(String code) {
        return switch (code) {
            case "INVALID_LOGIN" -> "Логин должен содержать 3–24 латинских символа, цифры или знак подчёркивания.";
            case "INVALID_PASSWORD" -> "Пароль должен содержать 8–128 символов без табуляции и управляющих знаков.";
            case "LOGIN_TAKEN" -> "Этот логин уже занят.";
            case "BAD_CREDENTIALS" -> "Неверный логин или пароль.";
            case "USER_ONLINE" -> "Этот пользователь уже вошёл с другого клиента.";
            case "ALREADY_LOGGED_IN" -> "Вы уже вошли в аккаунт.";
            case "AUTH_REQUIRED" -> "Сначала войдите в аккаунт.";
            case "ACCESS_DENIED" -> "Это лобби вам недоступно.";
            case "LOBBY_REQUIRED" -> "Сначала откройте лобби.";
            case "INVALID_MESSAGE" -> "Введите сообщение от 1 до " + Protocol.MAX_MESSAGE_LENGTH + " символов без табуляции.";
            case "LINE_TOO_LONG" -> "Сервер отклонил слишком длинную команду.";
            default -> "Сервер отклонил команду.";
        };
    }
}
