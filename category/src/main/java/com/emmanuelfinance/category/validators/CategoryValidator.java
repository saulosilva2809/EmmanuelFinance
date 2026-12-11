package com.emmanuelfinance.category.validators;

import com.emmanuelfinance.category.Category;
import com.emmanuelfinance.category.dto.UpdateCategoryDTO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class CategoryValidator {

    private final CategoryValidatorUtils utils;

    public final UpdateValidations update = new UpdateValidations();

    public class UpdateValidations {
        /**
         * Valida a alteração da categoria antes de aplicar os dados novos.
         *
         * @param category a categoria como está salva
         * @param data os dados da alteração
         */
        public void validate(Category category, UpdateCategoryDTO data) {
            utils.checkIfTheCategoryIsBeingUsed(category, data);
        }
    }
}
