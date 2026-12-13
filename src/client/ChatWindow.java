/** Текущее соединение или null после сброса. */
package client;

import common.Protocol;
import javafx.application.Application;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.collections.transformation.FilteredList;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.Stage;

import java.net.InetAddress;
import java.util.Arrays;
import java.util.Locale;
import java.util.prefs.Preferences;

/** Представление клиента и обработчик ответов в потоке JavaFX. */
public final class ChatWindow extends Application implements ChatClient.Listener {
    /** Контейнер экранов приложения. */
    private final VBox root = new VBox(16);
    /** Поле имени пользователя. */
    private final TextField login = new TextField();
    /** Поле скрытого ввода пароля. */
    private final PasswordField password = new PasswordField();
    /** Черновик текущей комнаты. */
    private final TextField draft = new TextField();
    /** Строка фильтрации переписки. */
    private final TextField search = new TextField();
    /** Подсказка или причина отказа. */
    private final Label status = new Label();
    /** Заголовок активного сеанса. */
    private final Label title = new Label();
    /** Доступные пользователю комнаты. */
    private final ListView<String> rooms = new ListView<>();
    /** Отфильтрованное представление переписки. */
    private final ListView<String> history = new ListView<>();
    /** Последние 500 событий текущей комнаты. */
    private final ObservableList<String> messages = FXCollections.observableArrayList();
    /** Повторное подключение после сбоя. */
    private final Button retry = new Button("Подключиться");
    /** Запрос на открытие выбранного лобби. */
    private final Button join = new Button("Открыть лобби");
    /** Отправка черновика. */
    private final Button send = new Button("Отправить");
    /** Форма регистрации и входа. */
    private final VBox form = new VBox(12);
    /** Область выбора комнаты и переписки. */
    private final HBox chat = new HBox(16);
    /** Хранилище выбранного масштаба. */
    private final Preferences settings = Preferences.userNodeForPackage(ChatWindow.class);
    /** Текущее соединение или null после сброса. */
    private ChatClient client;
    /** Адрес сервера из окружения или адрес обратной петли. */
    private String host;
    /** Порт подключения. */
    private int port;
    /** Подтверждённое имя или null до входа. */
    private String user;
    /** Имя открытой комнаты или null до подтверждения JOIN. */
    private String room;
    /** Готовность принять следующую команду. */
    private boolean ready;

    /** Создаёт компоненты окна в потоке JavaFX до вызова метода start. */
    public ChatWindow() {
    }

    /**
     * Проверяет порт, создаёт сцену и подключается к серверу.
     * @param stage главное окно JavaFX
     */
    @Override
    public void start(Stage stage) {
        try {
            port = Protocol.parsePort(getParameters().getRaw().toArray(String[]::new));
        } catch (IllegalArgumentException error) {
            new Alert(Alert.AlertType.ERROR, error.getMessage()).showAndWait();
            return;
        }
        String address = System.getenv("CHAT_SERVER_HOST");
        host = address == null || address.isBlank()
                ? InetAddress.getLoopbackAddress().getHostAddress() : address.strip();
        buildForm();
        buildChat();
        title.getStyleClass().add("title");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox header = new HBox(12, title, spacer, new Label("Масштаб, %"), scaleControl());
        header.setAlignment(Pos.CENTER_LEFT);
        status.setMaxWidth(Double.MAX_VALUE);
        status.setWrapText(true);
        root.getStyleClass().add("sheet");
        root.getChildren().addAll(header, form, chat, status, retry);
        root.setAlignment(Pos.CENTER);
        VBox.setVgrow(form, Priority.ALWAYS);
        VBox.setVgrow(chat, Priority.ALWAYS);
        form.managedProperty().bind(form.visibleProperty());
        chat.managedProperty().bind(chat.visibleProperty());
        ScrollPane pane = new ScrollPane(root);
        pane.setFitToWidth(true);
        pane.setFitToHeight(true);
        Scene scene = new Scene(pane, 810, 510);
        scene.getStylesheets().add(getClass().getResource("/chat.css").toExternalForm());
        stage.setTitle("Мессенджер  •  " + host + ":" + port);
        stage.setScene(scene);
        stage.show();
        connect();
    }

    /**
     * Создаёт редактор масштаба с восстановлением последнего значения.
     * @return переключатель в диапазоне от 50 до 400 процентов
     */
    private Spinner<Integer> scaleControl() {
        Spinner<Integer> scale = new Spinner<>(50, 400, settings.getInt("scale", 100), 10);
        scale.setEditable(true);
        scale.setPrefWidth(100);
        scale.setOnKeyPressed(event -> {
            if (event.getCode() == javafx.scene.input.KeyCode.ESCAPE) scale.cancelEdit();
        });
        scale.getValueFactory().setConverter(new javafx.util.converter.IntegerStringConverter() {
            /**
             * Сохраняет прежний масштаб при ошибке ввода.
             * @param value текст поля
             * @return новое или предыдущее значение
             */
            @Override
            public Integer fromString(String value) {
                try {
                    return Integer.valueOf(value.strip());
                } catch (NumberFormatException invalid) {
                    return scale.getValue();
                }
            }
        });
        scale.valueProperty().addListener((property, oldValue, value) -> applyScale(value));
        applyScale(scale.getValue());
        return scale;
    }

    /**
     * Изменяет размер шрифта без пересоздания сцены и сохраняет настройку.
     * @param percent масштаб в процентах
     */
    private void applyScale(int percent) {
        settings.putInt("scale", percent);
        root.setStyle("-fx-font-size: " + (0.15 * percent) + "px;");
    }

    /** Связывает ввод учётных данных с командами регистрации и входа. */
    private void buildForm() {
        login.setPromptText("Логин");
        password.setPromptText("Пароль");
        Button enter = new Button("Войти");
        Button register = new Button("Регистрация");
        enter.getStyleClass().add("primary");
        enter.setOnAction(event -> authenticate(Protocol.LOGIN));
        register.setOnAction(event -> authenticate(Protocol.REGISTER));
        password.setOnAction(event -> enter.fire());
        retry.setOnAction(event -> connect());
        retry.managedProperty().bind(retry.visibleProperty());
        Label heading = new Label("Вход в мессенджер");
        heading.getStyleClass().add("heading");
        HBox buttons = new HBox(10, enter, register);
        buttons.setAlignment(Pos.CENTER);
        form.setMaxWidth(420);
        form.setAlignment(Pos.CENTER);
        form.getChildren().addAll(heading, login, password, buttons,
                new Label("Для регистрации нужен пароль от 8 символов."));
    }

    /** Настраивает список комнат, фильтр, отображение сообщений и отправку. */
    private void buildChat() {
        Button logout = new Button("Выйти");
        logout.setOnAction(event -> connect());
        join.setOnAction(event -> request(Protocol.JOIN, rooms.getSelectionModel().getSelectedItem()));
        rooms.getSelectionModel().selectedItemProperty().addListener((property, old, selected) -> update());
        rooms.setPrefWidth(180);
        VBox sidebar = new VBox(10, new Label("Доступные лобби"), rooms, join, logout);
        VBox.setVgrow(rooms, Priority.ALWAYS);
        search.setPromptText("Поиск по переписке");
        FilteredList<String> filtered = new FilteredList<>(messages);
        history.setItems(filtered);
        history.setCellFactory(view -> new ListCell<>() {
            {
                setWrapText(true);
                prefWidthProperty().bind(view.widthProperty().subtract(24));
            }

            /**
             * Обновляет текст повторно используемой ячейки.
             * @param item строка сообщения
             * @param empty признак пустой ячейки
             */
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty ? null : item);
            }
        });
        search.textProperty().addListener((property, old, text) -> {
            String query = text.strip().toLowerCase(Locale.ROOT);
            filtered.setPredicate(line -> line.toLowerCase(Locale.ROOT).contains(query));
            history.setPlaceholder(new Label(query.isEmpty() ? "Нет сообщений" : "Совпадений нет"));
        });
        draft.setPromptText("Сообщение");
        draft.setOnAction(event -> send.fire());
        send.getStyleClass().add("primary");
        send.setOnAction(event -> request(Protocol.SEND, draft.getText()));
        HBox.setHgrow(draft, Priority.ALWAYS);
        VBox conversation = new VBox(10, search, history, new HBox(10, draft, send));
        VBox.setVgrow(history, Priority.ALWAYS);
        HBox.setHgrow(conversation, Priority.ALWAYS);
        chat.getChildren().addAll(sidebar, conversation);
    }

    /** Закрывает предыдущий сеанс и начинает новое подключение. */
    private void connect() {
        reset();
        client = new ChatClient(host, port, this);
        showStatus("Подключение…", false);
        client.connect();
    }

    /** Сбрасывает состояние входа и освобождает сетевой клиент. */
    private void reset() {
        if (client != null) client.close();
        client = null;
        ready = false;
        user = null;
        room = null;
        rooms.getItems().clear();
        password.clear();
        clearConversation();
        title.setText("Мессенджер");
    }

    /** Удаляет историю, поисковый запрос и черновик предыдущей комнаты. */
    private void clearConversation() {
        search.clear();
        draft.clear();
        messages.clear();
    }

    /**
     * Отправляет введённые данные и очищает поле пароля.
     * @param command команда LOGIN или REGISTER
     */
    private void authenticate(String command) {
        request(command, login.getText(), password.getText());
        password.clear();
    }

    /**
     * Блокирует повторный запрос до ответа сервера или возврата своего сообщения.
     * @param fields команда и аргументы
     */
    private void request(String... fields) {
        if (!ready) return;
        try {
            client.send(fields);
            ready = false;
            showStatus("Ожидание ответа…", false);
        } catch (IllegalArgumentException error) {
            showStatus(error.getMessage(), true);
        }
    }

    /** Согласует видимость форм и доступность кнопок с состоянием сеанса. */
    private void update() {
        retry.setVisible(client == null);
        form.setVisible(user == null);
        form.setDisable(!ready);
        chat.setVisible(user != null);
        join.setDisable(!ready || rooms.getSelectionModel().isEmpty());
        send.setDisable(!ready || room == null);
        draft.setEditable(!send.isDisabled());
    }

    /**
     * Обновляет строку состояния и набор доступных действий.
     * @param text текст уведомления
     * @param error признак отказа или ошибки
     */
    private void showStatus(String text, boolean error) {
        status.setText(text);
        status.setId(error ? "error" : "status");
        update();
    }

    /**
     * Разрешает вход после установки актуального соединения.
     * @param source источник уведомления
     */
    @Override
    public void onConnected(ChatClient source) {
        if (source != client) return;
        ready = true;
        showStatus("Подключено к " + host + ":" + port, false);
    }

    /**
     * Обрабатывает ответ текущего соединения и отличает своё подтверждение от чужого сообщения.
     * @param source источник ответа
     * @param response поля полученного кадра
     */
    @Override
    public void onResponse(ChatClient source, String[] response) {
        if (source != client) return;
        if (Protocol.MESSAGE.equals(response[0])) {
            if (response.length != 4 || !response[1].equals(room)) return;
            messages.add(response[2] + "    •    " + response[3]);
            if (messages.size() > 500) messages.remove(0);
            if (!history.getItems().isEmpty()) history.scrollTo(history.getItems().size() - 1);
            if (!response[2].equals(user)) return;
            draft.clear();
            ready = true;
            showStatus("Сообщение принято сервером", false);
            return;
        }
        ready = true;
        if (response.length < 2 && !Protocol.REGISTERED.equals(response[0])) {
            onDisconnected(source, "Некорректный ответ сервера.");
            return;
        }
        switch (response[0]) {
            case Protocol.REGISTERED -> showStatus("Аккаунт создан. Введите пароль и войдите.", false);
            case Protocol.LOGGED_IN -> {
                user = response[1];
                title.setText(user);
                request(Protocol.LIST);
            }
            case Protocol.LOBBIES -> {
                rooms.getItems().setAll(Arrays.copyOfRange(response, 1, response.length));
                rooms.getSelectionModel().selectFirst();
                showStatus("Выберите лобби для общения", false);
            }
            case Protocol.JOINED -> {
                if (!response[1].equals(room)) clearConversation();
                room = response[1];
                title.setText(user + "   /   #" + room);
                showStatus("Открыто лобби " + room, false);
                draft.requestFocus();
            }
            case Protocol.ERROR -> showStatus(errorText(response[1]), true);
            default -> onDisconnected(source, "Неизвестный ответ сервера.");
        }
    }

    /**
     * Возвращает форму входа и предлагает повторить подключение.
     * @param source источник события
     * @param message причина разрыва
     */
    @Override
    public void onDisconnected(ChatClient source, String message) {
        if (source != client) return;
        reset();
        showStatus(message, true);
    }

    /** Освобождает сетевые ресурсы при закрытии окна. */
    @Override
    public void stop() {
        if (client != null) client.close();
    }

    /**
     * Подбирает подсказку для серверного отказа.
     * @param code код ошибки
     * @return текст для строки состояния
     */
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
