package id.jawa.domain.model;

import java.util.List;

/**
 * One collection (product grouping) in a WhatsApp Business catalog.
 *
 * @param id Collection id
 * @param name Collection name
 * @param status Collection status string, if reported
 * @param products Products in the collection (page as returned)
 */
public record CatalogCollection(
    String id,
    String name,
    String status,
    List<CatalogProduct> products
) {}
