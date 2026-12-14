package com.rbdip.bookstore.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.rbdip.bookstore.purchase.PurchaseHistory;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ReviewServiceTest {

    private static final Long PRODUCT_ID = 7L;
    private static final int RATING = 5;

    @Mock
    private ReviewRepository reviewRepository;
    @Mock
    private PurchaseHistory purchaseHistory;

    private ReviewService service;

    @BeforeEach
    void setUp() {
        service = new ReviewService(reviewRepository, purchaseHistory);
    }

    @ParameterizedTest
    @CsvSource(nullValues = "NULL", textBlock = """
            false, NULL, anonymous
            true,  NULL, anonymous
            false, Anna, Anna
            true,  Anna, Anna
            """)
    void preservesReviewCreationRegardlessOfExistingPurchases(
            boolean purchasesExist, String author, String expectedAuthor) {
        when(purchaseHistory.hasPurchases()).thenReturn(purchasesExist);
        when(reviewRepository.save(any(Review.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Review review = service.addReview(PRODUCT_ID, author, RATING, "Useful book");

        assertThat(review.getProductId()).isEqualTo(PRODUCT_ID);
        assertThat(review.getAuthorName()).isEqualTo(expectedAuthor);
        assertThat(review.getRating()).isEqualTo(RATING);
        assertThat(review.getComment()).isEqualTo("Useful book");
        verify(purchaseHistory).hasPurchases();
        verify(reviewRepository).save(review);
    }

    @Test
    void listsReviewsWithoutConsultingPurchaseHistory() {
        List<Review> reviews = List.of(new Review(PRODUCT_ID, "Anna", RATING, null));
        when(reviewRepository.findByProductId(PRODUCT_ID)).thenReturn(reviews);

        assertThat(service.listReviews(PRODUCT_ID)).isSameAs(reviews);

        verifyNoInteractions(purchaseHistory);
    }
}
