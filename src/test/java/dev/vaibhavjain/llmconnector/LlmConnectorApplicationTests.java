package dev.vaibhavjain.llmconnector;

import static org.assertj.core.api.Assertions.assertThat;

import dev.vaibhavjain.llmconnector.model.ModelCatalog;
import dev.vaibhavjain.llmconnector.model.ModelDefinition;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class LlmConnectorApplicationTests {

	@Autowired
	private ModelCatalog modelCatalog;

	@Test
	void shippedConfigurationListsTheDefaultModels() {
		assertThat(modelCatalog.all()).extracting(ModelDefinition::id)
				.containsExactly("local-qwen", "groq-gpt-oss-20b", "gemini-flash", "claude-opus");
	}

	@Test
	void shippedDefaultIsTheLocalModelThatNeedsNoKey() {
		ModelDefinition defaultModel = modelCatalog.resolve(null, null);

		assertThat(defaultModel.id()).isEqualTo("local-qwen");
		assertThat(defaultModel.isAvailable()).isTrue();
	}

}
