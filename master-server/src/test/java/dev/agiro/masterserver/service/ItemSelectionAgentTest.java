package dev.agiro.masterserver.service;

import dev.agiro.masterserver.dto.ItemCatalogDto;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ItemSelectionAgentTest {

    @Test
    void numbersRunAcrossListsAndOnlyKnownEntriesAndFieldsAreKept() {
        var rank = new ItemCatalogDto.Field("system.rank", "Rank", null);
        var catalog = new ItemCatalogDto(List.of(
                list("skill", rank, "Climb", "Hide"),
                list("spell", rank, "Fly")), List.of());

        var items = ItemSelectionAgent.toItems(catalog, new ItemSelectionAgent.Selection("",
                List.of(0, 1, 99),
                List.of(new ItemSelectionAgent.Choice(1, Map.of("rank", 3, "madeUp", 1)), new ItemSelectionAgent.Choice(2, null))));

        assertEquals(List.of("Climb", "Hide", "Fly"), items.stream().map(i -> i.getName()).toList());
        assertEquals(List.of(Map.of(), Map.of("rank", 3), Map.of()), items.stream().map(i -> i.getSystem()).toList());
        assertEquals("spell/Fly", items.get(2).getSourceUuid());
    }

    @Test
    void onlyWhatAnExistingCharacterHasCountsAsStandard() {
        var catalog = new ItemCatalogDto(List.of(list("skill", new ItemCatalogDto.Field("system.rank", "Rank", 0), "Climb", "Hide", "Fly")),
                List.of(new ItemCatalogDto.ExampleItem("skill", "Climb", Map.of())));

        var items = ItemSelectionAgent.toItems(catalog, new ItemSelectionAgent.Selection("",
                List.of(0, 1, 2), List.of(new ItemSelectionAgent.Choice(2, Map.of("rank", 1)))));

        assertEquals(List.of("Climb", "Fly"), items.stream().map(i -> i.getName()).toList());
    }

    private ItemCatalogDto.ItemList list(String type, ItemCatalogDto.Field field, String... names) {
        return new ItemCatalogDto.ItemList(type, type, "Pack", List.of(field), java.util.Arrays.stream(names)
                .map(name -> new ItemCatalogDto.Entry(type + "/" + name, name, Map.of())).toList());
    }
}
