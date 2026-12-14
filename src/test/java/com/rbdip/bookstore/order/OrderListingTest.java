package com.rbdip.bookstore.order;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.rbdip.bookstore.customer.Customer;
import com.rbdip.bookstore.customer.CustomerService;
import com.rbdip.bookstore.reference.AbstractIntegrationTest;
import jakarta.persistence.EntityManagerFactory;
import java.util.List;
import java.util.Map;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

class OrderListingTest extends AbstractIntegrationTest {

    @Autowired
    private EntityManagerFactory entityManagerFactory;
    @Autowired
    private CustomerService customerService;
    @Autowired
    private OrderRepository orderRepository;

    @ParameterizedTest
    @ValueSource(ints = {1, 12})
    void fetchesDistinctCustomersAndProductsInOneQuery(int orderCount) {
        for (int i = 0; i < orderCount; i++) {
            Long firstProduct = createProduct("Book " + i + "-A");
            Long secondProduct = createProduct("Book " + i + "-B");
            CreateOrderRequest request = new CreateOrderRequest(
                    "Customer " + i, "Address " + i, null, "regular", null,
                    List.of(new CreateOrderRequest.Item(firstProduct, 1),
                            new CreateOrderRequest.Item(secondProduct, 2)));
            assertThat(restTemplate.postForEntity("/orders", request, JsonNode.class).getStatusCode())
                    .isEqualTo(HttpStatus.CREATED);
        }

        JsonNode orders = listOrdersInOneQuery();

        assertThat(orders.size()).isEqualTo(orderCount);
        for (JsonNode order : orders) {
            String customerName = order.path("customerFullName").asText();
            int index = Integer.parseInt(customerName.substring("Customer ".length()));
            assertThat(index).isBetween(0, orderCount - 1);
            assertThat(order.path("status").asText()).isEqualTo("new");
            JsonNode items = order.path("items");
            assertThat(items.size()).isEqualTo(2);
            assertThat(items.findValuesAsText("productName"))
                    .containsExactly("Book " + index + "-A", "Book " + index + "-B");
            assertThat(items.findValuesAsText("quantity")).containsExactly("1", "2");
        }
    }

    @Test
    void retainsExistingOrdersWithoutItems() {
        Customer customer = customerService.findOrCreate("Empty Order", "Test Address", null);
        Order saved = orderRepository.save(new Order(customer, "new"));

        JsonNode orders = listOrdersInOneQuery();

        assertThat(orders.size()).isEqualTo(1);
        assertThat(orders.get(0).path("id").asLong()).isEqualTo(saved.getId());
        assertThat(orders.get(0).path("customerFullName").asText()).isEqualTo("Empty Order");
        assertThat(orders.get(0).path("items").size()).isZero();
    }

    @Test
    void returnsAnEmptyListForAnEmptyDatabase() {
        assertThat(listOrdersInOneQuery().size()).isZero();
    }

    private JsonNode listOrdersInOneQuery() {
        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.clear();

        ResponseEntity<JsonNode> response = restTemplate.getForEntity("/orders", JsonNode.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().isArray()).isTrue();
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(1L);
        return response.getBody();
    }

    private Long createProduct(String name) {
        ResponseEntity<JsonNode> response = restTemplate.postForEntity(
                "/products", Map.of("name", name, "price", "20.00"), JsonNode.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody()).isNotNull();
        return response.getBody().path("id").asLong();
    }
}
