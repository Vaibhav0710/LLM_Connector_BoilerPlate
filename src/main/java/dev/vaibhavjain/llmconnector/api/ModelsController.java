package dev.vaibhavjain.llmconnector.api;

import dev.vaibhavjain.llmconnector.model.ModelCatalog;
import dev.vaibhavjain.llmconnector.usage.BudgetService;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Lists the models callers can use, with the tokens each has used and left. */
@RestController
@RequestMapping("/api/v1/models")
public class ModelsController {

    private final ModelCatalog modelCatalog;
    private final BudgetService budgetService;

    public ModelsController(ModelCatalog modelCatalog, BudgetService budgetService) {
        this.modelCatalog = modelCatalog;
        this.budgetService = budgetService;
    }

    @GetMapping
    public List<ModelResponse> listModels() {
        return modelCatalog.all().stream()
                .map(model -> ModelResponse.of(model, budgetService.budgetOf(model)))
                .toList();
    }
}
