package id.jawa.domain.model;

import java.util.List;

/**
 * One product in a WhatsApp Business catalog.
 *
 * @param id Product id
 * @param name Product name
 * @param description Product description
 * @param price Price in thousandths of the currency unit (WhatsApp wire form)
 * @param currency ISO currency code
 * @param retailerId Merchant retailer/SKU id
 * @param url Product URL
 * @param hidden Whether the product is hidden from the catalog
 * @param imageUrls Product image URLs (requested size)
 * @param reviewStatus Review status string, if reported
 * @param availability Availability string, if reported
 */
public record CatalogProduct(
    String id,
    String name,
    String description,
    long price,
    String currency,
    String retailerId,
    String url,
    boolean hidden,
    List<String> imageUrls,
    String reviewStatus,
    String availability
) {}
