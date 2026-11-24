package client;

import common.Protocol;

import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.plaf.FontUIResource;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GraphicsConfiguration;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.prefs.Preferences;

final class ChatWindow extends JFrame implements ChatClient.Listener {
    private static final long serialVersionUID = 1L;
    private static final String AUTH_SCREEN = "auth";
    private static final String CHAT_SCREEN = "chat";
    private static final String SCALE_SETTING = "scalePercent";
    private static final int MIN_SCALE = 50;
    private static final int MAX_SCALE = 400;

    private final String host;
    private final int port;
    private final DisplayScale displayScale;
    private final Preferences preferences = Preferences.userRoot().node("spbgut/messenger");
    private final Map<Object, Font> defaultFonts = new HashMap<>();
    private final int defaultScrollBarWidth = UIManager.getInt("ScrollBar.width");
    private final JMenu scaleMenu = new JMenu();
    private final JPanel root = new JPanel(new BorderLayout(0, 12));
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
    private final JScrollPane lobbyScroll = new JScrollPane(lobbyList);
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
    private double layoutScale = 1;
    private long currentScalePercent;

    ChatWindow(String host, int port, DisplayScale displayScale) {
        super("Мессенджер");
        this.host = host;
        this.port = port;
        this.displayScale = displayScale;
        content.add(createAuthPanel(), AUTH_SCREEN);
        content.add(createChatPanel(), CHAT_SCREEN);

        root.add(content, BorderLayout.CENTER);
        root.add(status, BorderLayout.SOUTH);
        setContentPane(root);

        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        createScaleMenu();
        int savedScale = preferences.getInt(SCALE_SETTING, 0);
        applyScale(savedScale >= MIN_SCALE && savedScale <= MAX_SCALE ? savedScale : 0);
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

    private JScrollPane createAuthPanel() {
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
        JPanel panel = new JPanel(new GridBagLayout());
        panel.add(form);
        JScrollPane scroll = new JScrollPane(panel);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        return scroll;
    }

    private JPanel createChatPanel() {
        lobbyList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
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

    private void createScaleMenu() {
        var defaults = UIManager.getLookAndFeelDefaults();
        for (Object key : List.copyOf(defaults.keySet())) {
            if (key instanceof String name && name.toLowerCase(Locale.ROOT).endsWith("font")
                    && defaults.get(key) instanceof Font font) {
                defaultFonts.put(key, font);
            }
        }

        JMenuItem system = new JMenuItem("Системный масштаб");
        system.addActionListener(event -> setScale(0));
        JMenuItem custom = new JMenuItem("Указать процент…");
        custom.addActionListener(event -> promptScale());
        scaleMenu.add(system);
        scaleMenu.add(custom);
        JMenuBar bar = new JMenuBar();
        bar.add(scaleMenu);
        setJMenuBar(bar);
    }

    private void promptScale() {
        String range = "Введите целое число от " + MIN_SCALE + " до " + MAX_SCALE + ".";
        String input = JOptionPane.showInputDialog(this, "Масштаб интерфейса в процентах. " + range,
                Long.toString(currentScalePercent));
        if (input == null) {
            return;
        }
        try {
            int percent = Integer.parseInt(input.strip());
            if (percent >= MIN_SCALE && percent <= MAX_SCALE) {
                setScale(percent);
                return;
            }
        } catch (NumberFormatException ignored) {
        }
        JOptionPane.showMessageDialog(this, range, "Масштаб интерфейса", JOptionPane.WARNING_MESSAGE);
    }

    private void setScale(int percent) {
        applyScale(percent);
        preferences.putInt(SCALE_SETTING, percent);
    }

    private void applyScale(int percent) {
        GraphicsConfiguration screen = getGraphicsConfiguration();
        double javaScale = screen.getDefaultTransform().getScaleX();
        double systemScale = displayScale.systemFactor(javaScale);
        double targetScale = percent == 0 ? systemScale : percent / 100.0;
        double factor = targetScale / (javaScale * displayScale.compositorScale());
        currentScalePercent = Math.round(targetScale * 100);
        scaleMenu.setText("Масштаб: " + currentScalePercent + "%");
        scaleMenu.getItem(0).setText("Системный масштаб (" + Math.round(systemScale * 100) + "%)");

        defaultFonts.forEach((key, font) -> UIManager.put(key,
                new FontUIResource(font.deriveFont((float) (font.getSize2D() * factor)))));
        UIManager.put("ScrollBar.width", scaled(defaultScrollBarWidth, factor));
        SwingUtilities.updateComponentTreeUI(this);

        int padding = scaled(16, factor);
        root.setBorder(BorderFactory.createEmptyBorder(padding, padding, padding, padding));
        lobbyScroll.setPreferredSize(new Dimension(scaled(170, factor), scaled(200, factor)));

        Rectangle bounds = screen.getBounds();
        Insets insets = Toolkit.getDefaultToolkit().getScreenInsets(screen);
        int availableWidth = bounds.width - insets.left - insets.right;
        int availableHeight = bounds.height - insets.top - insets.bottom;
        double sizeRatio = factor / layoutScale;
        int width = getWidth() == 0 ? scaled(720, factor) : scaled(getWidth(), sizeRatio);
        int height = getHeight() == 0 ? scaled(480, factor) : scaled(getHeight(), sizeRatio);
        layoutScale = factor;
        setMinimumSize(new Dimension(Math.min(availableWidth, scaled(570, factor)),
                Math.min(availableHeight, scaled(360, factor))));
        if ((getExtendedState() & MAXIMIZED_BOTH) == 0) {
            setSize(Math.min(availableWidth, width), Math.min(availableHeight, height));
            if (isShowing()) {
                int left = bounds.x + insets.left;
                int top = bounds.y + insets.top;
                setLocation(Math.max(left, Math.min(getX(), left + availableWidth - getWidth())),
                        Math.max(top, Math.min(getY(), top + availableHeight - getHeight())));
            }
        }
        revalidate();
    }

    private static int scaled(int size, double factor) {
        return Math.max(1, (int) Math.round(size * factor));
    }

    void connect() {
        if (client == null) {
            status.setText("Подключение к серверу…");
            client = new ChatClient(host, port, this);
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
