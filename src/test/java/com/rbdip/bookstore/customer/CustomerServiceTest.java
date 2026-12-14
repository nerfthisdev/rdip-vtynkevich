package com.rbdip.bookstore.customer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.when;

import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class CustomerServiceTest {

    @Mock
    private CustomerRepository repository;

    private CustomerService service;

    @BeforeEach
    void setUp() {
        service = new CustomerService(repository);
    }

    @Test
    void resolvesExistingCustomerUsingUnchangedContactDetailsAndSplitName() {
        Customer existing = new Customer("Ann  Smith", "Address", null);
        when(repository.findByFirstNameAndLastNameAndAddressAndPhone("Ann", " Smith", "Address", null))
                .thenReturn(Optional.of(existing));

        assertThat(service.findOrCreate("Ann  Smith", "Address", null)).isSameAs(existing);

        InOrder calls = inOrder(repository);
        calls.verify(repository).insertIfAbsent("Ann", " Smith", "Address", null);
        calls.verify(repository).findByFirstNameAndLastNameAndAddressAndPhone("Ann", " Smith", "Address", null);
        calls.verifyNoMoreInteractions();
    }

    @Test
    void resolvesNewMononymCustomerWithEmptyLastName() {
        Customer saved = new Customer("Cher", null, "+70000000000");
        when(repository.insertIfAbsent("Cher", "", null, "+70000000000")).thenReturn(1);
        when(repository.findByFirstNameAndLastNameAndAddressAndPhone("Cher", "", null, "+70000000000"))
                .thenReturn(Optional.of(saved));

        assertThat(service.findOrCreate("Cher", null, "+70000000000")).isSameAs(saved);
    }

    @Test
    void failsIfCustomerCannotBeResolvedAfterInsert() {
        when(repository.findByFirstNameAndLastNameAndAddressAndPhone("Ivan", "Petrov", "Address", null))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.findOrCreate("Ivan Petrov", "Address", null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("customer could not be resolved");
    }
}
