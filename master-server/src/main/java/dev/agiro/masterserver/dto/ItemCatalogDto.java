package dev.agiro.masterserver.dto;

import java.util.List;
import java.util.Map;

/**
 * Ready-made items of the user's world and compendia that a character can be given.
 *
 * @param example items of an existing character of the same type
 */
public record ItemCatalogDto(List<ItemList> lists, List<ExampleItem> example) {

    /**
     * Items of one type from one compendium.
     *
     * @param fields the ones a character may change
     */
    public record ItemList(String type, String label, String source, List<Field> fields, List<Entry> entries) {
    }

    /** @param value only when all the entries of the list share it */
    public record Field(String path, String label, Object value) {
    }

    public record Entry(String uuid, String name, Map<String, Object> values) {
    }

    public record ExampleItem(String type, String name, Map<String, Object> values) {
    }
}
