package com.emmanuelfinance.category.validators;

import com.emmanuelfinance.category.Category;
import com.emmanuelfinance.category.CategoryTestDataBuilder;
import com.emmanuelfinance.category.dto.UpdateCategoryDTO;
import com.emmanuelfinance.category.exceptions.CategoryDomainException;
import com.emmanuelfinance.category.exceptions.CategoryErrorCode;
import com.emmanuelfinance.shared.enums.TypeTransactionEnum;
import com.emmanuelfinance.shared.modules.transaction.transaction.TransactionClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("Deve validar as regras da categoria")
class CategoryValidatorUtilsTest {

    @Mock
    private TransactionClient transactionClient;

    @InjectMocks
    private CategoryValidatorUtils categoryValidatorUtils;

    private Category category;

    @BeforeEach
    void setUp() {
        // a categoria do builder é de receita
        category = CategoryTestDataBuilder.categoryEntity(
                CategoryTestDataBuilder.createCategoryDTO(), UUID.randomUUID(), false
        );
    }

    @Nested
    @DisplayName("Cenários do checkIfTheCategoryIsBeingUsed")
    class CheckIfTheCategoryIsBeingUsedTests {

        @Test
        @DisplayName("Deve recusar a troca de tipo quando a categoria já foi usada")
        void shouldRefuseTypeChangeWhenCategoryIsUsed() {
            when(transactionClient.isCategoryUsed(category.getId())).thenReturn(true);
            UpdateCategoryDTO data = new UpdateCategoryDTO(null, TypeTransactionEnum.EXPENSE);

            CategoryDomainException exception = assertThrows(CategoryDomainException.class,
                    () -> categoryValidatorUtils.checkIfTheCategoryIsBeingUsed(category, data));

            assertEquals(CategoryErrorCode.CATEGORY_IN_USE_TYPE_CHANGE, exception.getErrorCode());
        }

        @Test
        @DisplayName("Deve aceitar a troca de tipo quando a categoria não foi usada")
        void shouldAcceptTypeChangeWhenCategoryIsNotUsed() {
            when(transactionClient.isCategoryUsed(category.getId())).thenReturn(false);
            UpdateCategoryDTO data = new UpdateCategoryDTO(null, TypeTransactionEnum.EXPENSE);

            assertDoesNotThrow(() -> categoryValidatorUtils.checkIfTheCategoryIsBeingUsed(category, data));
        }

        @Test
        @DisplayName("Não deve consultar o transaction quando o tipo enviado for o mesmo")
        void shouldNotCallTransactionWhenTypeIsTheSame() {
            UpdateCategoryDTO data = new UpdateCategoryDTO("Novo nome", TypeTransactionEnum.INCOME);

            assertDoesNotThrow(() -> categoryValidatorUtils.checkIfTheCategoryIsBeingUsed(category, data));

            verify(transactionClient, never()).isCategoryUsed(any());
        }

        @Test
        @DisplayName("Não deve consultar o transaction quando o tipo não for enviado")
        void shouldNotCallTransactionWhenTypeIsNull() {
            UpdateCategoryDTO data = new UpdateCategoryDTO("Novo nome", null);

            assertDoesNotThrow(() -> categoryValidatorUtils.checkIfTheCategoryIsBeingUsed(category, data));

            verify(transactionClient, never()).isCategoryUsed(any());
        }
    }
}
