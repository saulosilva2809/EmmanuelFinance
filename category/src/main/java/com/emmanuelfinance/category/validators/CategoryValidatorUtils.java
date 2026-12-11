package com.emmanuelfinance.category.validators;

import com.emmanuelfinance.category.Category;
import com.emmanuelfinance.category.dto.UpdateCategoryDTO;
import com.emmanuelfinance.category.exceptions.CategoryDomainException;
import com.emmanuelfinance.category.exceptions.CategoryErrorCode;
import com.emmanuelfinance.shared.modules.transaction.transaction.TransactionClient;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class CategoryValidatorUtils {

    private final TransactionClient transactionClient;

    /**
     * Verifica se o tipo da categoria pode ser trocado.
     *
     * <p>Regras:
     * <ul>
     *     <li>Categoria que já tem transações, inclusive excluídas, não troca de tipo</li>
     *     <li>Mandar o mesmo tipo, ou não mandar tipo, não é troca</li>
     * </ul>
     *
     * @param category a categoria como está salva, ainda com o tipo antigo
     * @param data os dados da alteração
     *
     * @throws CategoryDomainException caso o tipo mude e a categoria já tenha sido usada
     */
    public void checkIfTheCategoryIsBeingUsed(Category category, UpdateCategoryDTO data) {
        // só pergunta ao transaction quando o tipo muda de verdade: trocar só o nome não depende dele estar no ar
        if (data.type() != null && data.type() != category.getType()) {
            // a pergunta vai direto, sem cache: uma transação recém-criada precisa contar
            if (transactionClient.isCategoryUsed(category.getId())) {
                throw new CategoryDomainException(CategoryErrorCode.CATEGORY_IN_USE_TYPE_CHANGE);
            }
        }
    }
}
