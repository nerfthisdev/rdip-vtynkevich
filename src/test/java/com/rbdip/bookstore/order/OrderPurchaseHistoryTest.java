package com.rbdip.bookstore.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class OrderPurchaseHistoryTest {

    @Mock
    private OrderRepository orderRepository;
    @Mock
    private OrderItemRepository orderItemRepository;
    @InjectMocks
    private OrderPurchaseHistory purchaseHistory;

    @Test
    void reportsNoPurchasesWhenThereAreNoOrders() {
        when(orderRepository.existsByIdIsNotNull()).thenReturn(false);

        assertThat(purchaseHistory.hasPurchases()).isFalse();

        verifyNoInteractions(orderItemRepository);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void requiresItemsAsWellAsAnOrder(boolean itemsExist) {
        when(orderRepository.existsByIdIsNotNull()).thenReturn(true);
        when(orderItemRepository.existsByIdIsNotNull()).thenReturn(itemsExist);

        assertThat(purchaseHistory.hasPurchases()).isEqualTo(itemsExist);
    }
}
