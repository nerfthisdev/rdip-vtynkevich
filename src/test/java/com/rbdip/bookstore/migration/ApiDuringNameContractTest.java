package com.rbdip.bookstore.migration;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rbdip.bookstore.BookstoreApplication;
import com.rbdip.bookstore.order.CreateOrderRequest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Exercises the deployed application while the obsolete column is removed. */
@Testcontainers
class ApiDuringNameContractTest {

    private static final String LEGACY_NAME = "Legacy  Customer ";
    private static final String LIVE_NAME = "Live  Customer ";

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("bookstore_api_contract")
            .withUsername("bookstore")
            .withPassword("bookstore");

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void servesReadsAndWritesThroughoutContractWithoutRestartingApplication() throws Exception {
        JdbcTemplate jdbc = jdbcTemplate();
        migrate("2");
        seedLegacyOrder(jdbc);
        migrate("4");

        try (ConfigurableApplicationContext application = startApplication();
                HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()) {
            int port = ((WebServerApplicationContext) application).getWebServer().getPort();
            URI orders = URI.create("http://localhost:" + port + "/orders");
            String request = mapper.writeValueAsString(new CreateOrderRequest(
                    LIVE_NAME, "Live address", null, "regular", null,
                    List.of(new CreateOrderRequest.Item(1L, 1))));
            writeOrder(http, orders, request);
            assertThat(jdbc.queryForObject(
                    "SELECT full_name FROM customers WHERE first_name = 'Live'", String.class))
                    .isEqualTo(LIVE_NAME);

            try (ApiLoad load = new ApiLoad()) {
                load.start(() -> readOrders(http, orders), () -> writeOrder(http, orders, request));
                load.awaitStarted();

                migrate("5");

                load.contractFinished();
                load.awaitRequestsAfterContract();
            }
            readOrders(http, orders);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM orders", Long.class)).isGreaterThan(2L);
            assertThat(jdbc.queryForList("""
                    SELECT column_name FROM information_schema.columns
                    WHERE table_schema = 'public' AND table_name = 'customers'
                    """, String.class)).contains("first_name", "last_name").doesNotContain("full_name");
        }
    }

    private void readOrders(HttpClient http, URI uri) throws Exception {
        HttpResponse<String> response = http.send(
                HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode orders = mapper.readTree(response.body());
        assertThat(orders.isArray()).isTrue();
        assertThat(orders.findValuesAsText("customerFullName")).contains(LEGACY_NAME, LIVE_NAME);
        assertThat(orders.get(0).path("items").isArray()).isTrue();
    }

    private void writeOrder(HttpClient http, URI uri, String body) throws Exception {
        HttpResponse<String> response = http.send(HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(10)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(201);
        JsonNode order = mapper.readTree(response.body());
        assertThat(order.path("id").asLong()).isPositive();
        assertThat(order.path("status").asText()).isEqualTo("new");
    }

    private static void seedLegacyOrder(JdbcTemplate jdbc) {
        jdbc.update("INSERT INTO customers (full_name, address) VALUES (?, ?)", LEGACY_NAME, "Legacy address");
        jdbc.update("INSERT INTO products (name, price) VALUES ('Migration book', 20.00)");
        jdbc.update("INSERT INTO orders (customer_id, status) VALUES (1, 'new')");
        jdbc.update("INSERT INTO order_items (order_id, product_id, quantity) VALUES (1, 1, 2)");
    }

    private static ConfigurableApplicationContext startApplication() {
        return new SpringApplicationBuilder(BookstoreApplication.class).run(
                "--server.port=0",
                "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                "--spring.datasource.username=" + POSTGRES.getUsername(),
                "--spring.datasource.password=" + POSTGRES.getPassword(),
                "--spring.flyway.target=4",
                "--spring.jpa.properties.hibernate.generate_statistics=false",
                "--logging.level.root=WARN");
    }

    private static JdbcTemplate jdbcTemplate() {
        PGSimpleDataSource dataSource = new PGSimpleDataSource();
        dataSource.setUrl(POSTGRES.getJdbcUrl());
        dataSource.setUser(POSTGRES.getUsername());
        dataSource.setPassword(POSTGRES.getPassword());
        return new JdbcTemplate(dataSource);
    }

    private static void migrate(String target) {
        Flyway.configure().dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration").target(target).load().migrate();
    }

    @FunctionalInterface
    private interface ApiRequest {
        void send() throws Exception;
    }

    private static final class ApiLoad implements AutoCloseable {

        private final ExecutorService executor = Executors.newFixedThreadPool(2);
        private final AtomicBoolean running = new AtomicBoolean(true);
        private final AtomicBoolean contracted = new AtomicBoolean();
        private final CountDownLatch started = new CountDownLatch(2);
        private final CountDownLatch afterContract = new CountDownLatch(2);
        private final ConcurrentLinkedQueue<Throwable> errors = new ConcurrentLinkedQueue<>();

        void start(ApiRequest reader, ApiRequest writer) {
            submit(reader);
            submit(writer);
        }

        private void submit(ApiRequest request) {
            executor.submit(() -> {
                boolean reported = false;
                try {
                    request.send();
                    started.countDown();
                    while (running.get()) {
                        boolean startedAfterContract = contracted.get();
                        request.send();
                        if (startedAfterContract && !reported) {
                            afterContract.countDown();
                            reported = true;
                        }
                    }
                } catch (Exception | AssertionError failure) {
                    errors.add(failure);
                }
            });
        }

        void awaitStarted() throws InterruptedException {
            assertThat(started.await(20, TimeUnit.SECONDS)).as("both API workloads started").isTrue();
            assertThat(errors).isEmpty();
        }

        void contractFinished() {
            contracted.set(true);
        }

        void awaitRequestsAfterContract() throws InterruptedException {
            assertThat(afterContract.await(20, TimeUnit.SECONDS)).as("reads and writes continued after contract").isTrue();
            assertThat(errors).isEmpty();
        }

        @Override
        public void close() throws InterruptedException {
            running.set(false);
            executor.shutdown();
            assertThat(executor.awaitTermination(20, TimeUnit.SECONDS)).isTrue();
            assertThat(errors).isEmpty();
        }
    }
}
