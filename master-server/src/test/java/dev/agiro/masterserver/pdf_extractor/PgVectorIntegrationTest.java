package dev.agiro.masterserver.pdf_extractor;

import dev.agiro.masterserver.dto.BookDto;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Needs PostgreSQL with pgvector. Embeddings are faked and every test is rolled back. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Transactional
class PgVectorIntegrationTest {

    private static final String WORLD = "pgvector-test-world";
    private static final String BOOK = "pgvector-test-book";

    @Autowired
    VectorStore vectorStore;
    @Autowired
    IngestionPipeline pipeline;

    @Test
    void filtersByMetadataLikeTheRagServices() {
        vectorStore.add(List.of(
                doc("rules", "rules", "raw_chunk"),
                doc("spells", "spells", "raw_chunk"),
                doc("npc", "bestiary", "extracted_entity")));

        assertEquals(List.of("spells"), search("world_id == '%s' && chunk_type == 'spells'"));
        assertEquals(List.of("npc"), search("world_id == '%s' && document_type == 'extracted_entity'"));
        assertEquals(List.of("npc", "rules"),
                search("world_id == '%s' && (chunk_type == 'rules' || chunk_type == 'bestiary')"));
        assertEquals(List.of(), search("world_id == '%s' && foundry_system == 'other'"));
    }

    @Test
    void storesTextWithNulCharacters() {
        Document dirty = new Document("a\u0000b", Map.of("world_id", WORLD, "nested", Map.of("k", List.of("x\u0000y"))));

        vectorStore.add(List.of(IngestionPipeline.withoutNulChars(dirty)));

        assertEquals(List.of("ab"), search("world_id == '%s'"));
    }

    @Test
    void rebuildsTheBookRegistryFromStoredChunks() {
        vectorStore.add(List.of(
                doc("one", "rules", "raw_chunk"),
                doc("two", "rules", "raw_chunk"),
                doc("npc", "bestiary", "extracted_entity")));
        try {
            pipeline.rebuildBookRegistry();

            BookDto book = pipeline.getBook(BOOK).orElseThrow();
            assertEquals(WORLD, book.getWorldId());
            assertEquals("Manual", book.getBookTitle());
            assertEquals("pdf", book.getSourceType());
            assertEquals(2, book.getChunkCount());
            assertEquals(1, book.getEntityCount());
        } finally {
            pipeline.deleteBook(BOOK);
        }
    }

    private List<String> search(String filter) {
        return vectorStore.similaritySearch(SearchRequest.builder()
                        .query("anything").topK(6).filterExpression(filter.formatted(WORLD)).build())
                .stream().map(Document::getText).sorted().toList();
    }

    private static Document doc(String text, String chunkType, String documentType) {
        return new Document(text, Map.of("book_id", BOOK, "world_id", WORLD, "foundry_system", "dnd5e",
                "book_title", "Manual", "file_name", "manual.pdf",
                "chunk_type", chunkType, "document_type", documentType));
    }

    @TestConfiguration
    static class FakeEmbeddings {
        @Bean
        @Primary
        EmbeddingModel fakeEmbeddingModel() {
            return new EmbeddingModel() {
                @Override
                public EmbeddingResponse call(EmbeddingRequest request) {
                    return new EmbeddingResponse(IntStream.range(0, request.getInstructions().size())
                            .mapToObj(i -> new Embedding(vector(), i)).toList());
                }

                @Override
                public float[] embed(Document document) {
                    return vector();
                }

                private float[] vector() {
                    float[] v = new float[1536];
                    v[0] = 1f;
                    return v;
                }
            };
        }
    }
}
