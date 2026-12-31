package dev.agiro.masterserver.pdf_extractor;

import dev.agiro.masterserver.dto.BookDto;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class IngestionReplacementTest {

    @Test
    void onlyAFinishedImportOfTheSameSourceIsReplaced() {
        BookDto pack = book("new", "coc", "compendium", "CoC7.skills", "Skills", "STORING");

        assertTrue(IngestionPipeline.isPreviousImport(book("old", "coc", "compendium", "CoC7.skills", "Habilitats", "COMPLETED"), pack));
        assertFalse(IngestionPipeline.isPreviousImport(pack, pack));
        assertFalse(IngestionPipeline.isPreviousImport(book("old", "coc", "compendium", "CoC7.skills", "Skills", "PARSING"), pack));
        assertFalse(IngestionPipeline.isPreviousImport(book("old", "other", "compendium", "CoC7.skills", "Skills", "COMPLETED"), pack));
        assertFalse(IngestionPipeline.isPreviousImport(book("old", "coc", "compendium", "CoC7.items", "Skills", "COMPLETED"), pack));

        BookDto pdf = book("new", "coc", "pdf", "rules.pdf", "Keeper", "STORING");
        assertTrue(IngestionPipeline.isPreviousImport(book("old", "coc", "pdf", "rules.pdf", "Keeper", "COMPLETED"), pdf));
        assertFalse(IngestionPipeline.isPreviousImport(book("old", "coc", "pdf", "rules.pdf", "Player", "COMPLETED"), pdf));
    }

    @Test
    void twoSimultaneousImportsLeaveOneCopyAndAnActiveOneCannotBeDeleted() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        var pipeline = new IngestionPipeline(null, null, null, null, null, null, jdbc);
        BookDto first = book("first", "coc", "compendium", "CoC7.skills", "Skills", "STORING");
        BookDto second = book("second", "coc", "compendium", "CoC7.skills", "Skills", "STORING");
        pipeline.register(first);
        pipeline.register(second);

        assertThrows(IllegalStateException.class, () -> pipeline.deleteBook("first"));
        verifyNoInteractions(jdbc);

        pipeline.completeReplacingPrevious(first);
        assertTrue(pipeline.getBook("second").isPresent());
        pipeline.completeReplacingPrevious(second);
        assertEquals(List.of(second), pipeline.getBooksByWorld("coc"));
        assertEquals("COMPLETED", second.getStatus());
    }

    private BookDto book(String id, String world, String type, String source, String title, String status) {
        return BookDto.builder().bookId(id).worldId(world).sourceType(type).sourceId(source).bookTitle(title).status(status).build();
    }
}
