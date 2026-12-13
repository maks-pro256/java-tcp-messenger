package server;

import common.Protocol;
import org.junit.jupiter.api.Test;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** Проверка настоящих обработчиков через локальные TCP-соединения. */
class MessengerTest {
    /** Отдельный сервер для каждой проверки. */
    private final ChatState state = new ChatState("demoAlice2026");

    /** Тестовый TCP-клиент, связанный с собственным обработчиком. */
    private class Peer implements AutoCloseable {
        /** Клиентская сторона соединения. */
        final Socket socket;
        /** Ответы обработчика. */
        final BufferedReader input;
        /** Поток команд. */
        final BufferedWriter output;
        /** Поток серверной стороны. */
        final Thread handler;

        /**
         * Открывает соединение через свободный локальный порт.
         * @throws IOException если соединение создать не удалось
         */
        Peer() throws IOException {
            try (var server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
                socket = new Socket(server.getInetAddress(), server.getLocalPort());
                socket.setSoTimeout(5000);
                input = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                output = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
                handler = new Thread(new ClientSession(server.accept(), state));
                handler.start();
            }
        }

        /**
         * Дожидается готовности второго клиента и отправляет команду.
         * @param start точка синхронизации клиентов
         * @param request команда без завершающего LF
         * @return первый кадр ответа
         * @throws Exception при ошибке синхронизации или обмена
         */
        String requestAfter(CyclicBarrier start, String request) throws Exception {
            start.await(5, TimeUnit.SECONDS);
            Protocol.write(output, request);
            return input.readLine();
        }

        /**
         * Проверяет один ответ сервера.
         * @param request команда
         * @param expected ожидаемый ответ
         * @throws IOException при сбое передачи
         */
        void exchange(String request, String expected) throws IOException {
            Protocol.write(output, request);
            assertEquals(expected, input.readLine());
        }

        /**
         * Регистрирует bob и подтверждает его вход.
         * @throws IOException при сбое передачи
         */
        void registerBob() throws IOException {
            exchange("REGISTER\tbob\tpassword", "REGISTERED");
            exchange("LOGIN\tbob\tpassword", "LOGGED_IN\tbob");
        }

        /**
         * Закрывает соединение и проверяет завершение обработчика.
         * @throws Exception при сбое закрытия или прерывании ожидания
         */
        @Override
        public void close() throws Exception {
            socket.close();
            handler.join(5000);
            assertFalse(handler.isAlive());
        }
    }

    /**
     * Проверяет доставку двум участникам и изоляцию закрытой комнаты.
     * @throws Exception при ошибке взаимодействия с сервером
     */
    @Test
    void sharesGeneralButIsolatesPrivate() throws Exception {
        try (Peer alice = new Peer(); Peer bob = new Peer()) {
            bob.registerBob();
            alice.exchange("LOGIN\talice\tdemoAlice2026", "LOGGED_IN\talice");
            alice.exchange("LIST", "LOBBIES\tgeneral\tprivate");
            bob.exchange("LIST", "LOBBIES\tgeneral");
            alice.exchange("JOIN\tgeneral", "JOINED\tgeneral");
            bob.exchange("JOIN\tgeneral", "JOINED\tgeneral");
            bob.exchange("JOIN\tprivate", "ERROR\tACCESS_DENIED");
            String event = "MESSAGE\tgeneral\tbob\tПривет!";
            bob.exchange("SEND\tПривет!", event);
            assertEquals(event, alice.input.readLine());
            alice.exchange("JOIN\tprivate", "JOINED\tprivate");
            alice.exchange("SEND\tТест", "MESSAGE\tprivate\talice\tТест");
            bob.socket.setSoTimeout(200);
            assertThrows(SocketTimeoutException.class, bob.input::readLine);
        }
    }

    /**
     * Проверяет продолжение диалога после отказов в том же соединении.
     * @throws Exception при ошибке взаимодействия с сервером
     */
    @Test
    void recoversFromErrorsWithoutReconnecting() throws Exception {
        try (Peer bob = new Peer()) {
            bob.exchange("LIST", "ERROR\tAUTH_REQUIRED");
            bob.exchange("LOGIN", "ERROR\tBAD_FORMAT");
            bob.exchange("OTHER", "ERROR\tUNKNOWN_COMMAND");
            bob.exchange("REGISTER\tb!\tpassword", "ERROR\tINVALID_LOGIN");
            bob.exchange("REGISTER\tbob\t1234567", "ERROR\tINVALID_PASSWORD");
            bob.exchange("REGISTER\tbob\tpassword", "REGISTERED");
            bob.exchange("REGISTER\tbob\tpassword", "ERROR\tLOGIN_TAKEN");
            bob.exchange("LOGIN\tbob\tpassword2", "ERROR\tBAD_CREDENTIALS");
            bob.exchange("LOGIN\tbob\tpassword", "LOGGED_IN\tbob");
            bob.exchange("SEND\tтекст", "ERROR\tLOBBY_REQUIRED");
        }
    }

    /**
     * Проверяет пустое сообщение и границу в 500 единиц UTF-16.
     * @throws Exception при ошибке взаимодействия с сервером
     */
    @Test
    void boundsMessageLength() throws Exception {
        try (Peer bob = new Peer()) {
            bob.registerBob();
            bob.exchange("JOIN\tgeneral", "JOINED\tgeneral");
            String max = "я".repeat(500);
            bob.exchange("SEND\t ", "ERROR\tINVALID_MESSAGE");
            bob.exchange("SEND\t" + max + "я", "ERROR\tINVALID_MESSAGE");
            bob.exchange("SEND\t" + max, "MESSAGE\tgeneral\tbob\t" + max);
        }
    }

    /**
     * Проверяет повторный вход после завершения предыдущего сеанса.
     * @throws Exception при ошибке взаимодействия с сервером
     */
    @Test
    void releasesAccountOnDisconnect() throws Exception {
        try (Peer second = new Peer()) {
            try (Peer first = new Peer()) {
                first.registerBob();
                second.exchange("LOGIN\tbob\tpassword", "ERROR\tUSER_ONLINE");
            }
            second.exchange("LOGIN\tbob\tpassword", "LOGGED_IN\tbob");
        }
    }

    /**
     * Запускает одну команду в двух соединениях с общей точкой старта.
     * @param request кадр без завершающего LF
     * @param success ожидаемое подтверждение одного клиента
     * @param refusal ответ проигравшему клиенту
     * @throws Exception при ошибке соединения или превышении времени ожидания
     */
    private void race(String request, String success, String refusal) throws Exception {
        ExecutorService workers = Executors.newFixedThreadPool(2);
        CyclicBarrier start = new CyclicBarrier(2);
        try (Peer first = new Peer(); Peer second = new Peer()) {
            Future<String> left = workers.submit(() -> first.requestAfter(start, request));
            Future<String> right = workers.submit(() -> second.requestAfter(start, request));
            String a = left.get(10, TimeUnit.SECONDS);
            String b = right.get(10, TimeUnit.SECONDS);
            assertTrue(success.equals(a) && refusal.equals(b) || success.equals(b) && refusal.equals(a),
                    () -> "Получены ответы " + a + " и " + b);
        } finally {
            workers.shutdownNow();
        }
    }

    /**
     * Проверяет атомарную регистрацию при одновременном выборе имени.
     * @throws Exception при сбое обмена между клиентами и сервером
     */
    @Test
    void concurrentRegistrationHasOneWinner() throws Exception {
        race("REGISTER\tbob\tpassword", "REGISTERED", "ERROR\tLOGIN_TAKEN");
    }

    /**
     * Проверяет, что только одно из двух соединений получит сеанс alice.
     * @throws Exception при сбое обмена между клиентами и сервером
     */
    @Test
    void concurrentLoginHasOneWinner() throws Exception {
        race("LOGIN\talice\tdemoAlice2026", "LOGGED_IN\talice", "ERROR\tUSER_ONLINE");
    }
}
