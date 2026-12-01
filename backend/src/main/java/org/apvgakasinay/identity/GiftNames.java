package org.apvgakasinay.identity;

/**
 * How the identity module names a gift in its audit records (contract/email.md 10): by the public
 * identifier ({@code don_…}) every gift audit record uses, never by its database number. Given by
 * the donations module, which owns gifts; the identity module knows only this interface.
 */
public interface GiftNames {

    /** The gift's public identifier, or null if there is no such gift. */
    String publicId(long giftId);
}
