package com.rbdip.bookstore.customer;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class CustomerNameTest {

    @ParameterizedTest
    @MethodSource("names")
    void preservesNameAndContactDetails(String fullName, String firstName, String lastName) {
        CustomerName name = CustomerName.fromFullName(fullName);
        Customer customer = new Customer(fullName, "Address", null);

        assertThat(name.firstName()).isEqualTo(firstName);
        assertThat(name.lastName()).isEqualTo(lastName);
        assertThat(name.fullName()).isEqualTo(fullName);
        assertThat(customer.getFirstName()).isEqualTo(firstName);
        assertThat(customer.getLastName()).isEqualTo(lastName);
        assertThat(customer.getFullName()).isEqualTo(fullName);
        assertThat(customer.getAddress()).isEqualTo("Address");
        assertThat(customer.getPhone()).isNull();
    }

    static Stream<Arguments> names() {
        return Stream.of(
                Arguments.of("Ivan Petrov", "Ivan", "Petrov"),
                Arguments.of("Ada de Lovelace", "Ada", "de Lovelace"),
                Arguments.of("Cher", "Cher", ""),
                Arguments.of("Иван Петров", "Иван", "Петров"),
                Arguments.of("名字 姓氏", "名字", "姓氏"),
                Arguments.of(" Ann", "", "Ann"),
                Arguments.of("Ann  Smith", "Ann", " Smith"),
                Arguments.of("Ann ", "Ann ", ""),
                Arguments.of("  ", "", " "),
                Arguments.of(" ", " ", ""),
                Arguments.of("", "", ""),
                Arguments.of("Анна\tМария", "Анна\tМария", ""));
    }
}
