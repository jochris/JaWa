package id.jawa.domain.model;

import java.util.List;

/**
 * One page of a WhatsApp Business catalog.
 *
 * @param products Products on this page
 * @param nextPageCursor Cursor for the next page, or null when exhausted
 */
public record Catalog(List<CatalogProduct> products, String nextPageCursor) {}
