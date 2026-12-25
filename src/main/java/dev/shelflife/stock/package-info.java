/**
 * Batches of stock with an expiry date, and picking them first-expired-first-out (FEFO).
 * {@link dev.shelflife.stock.Fefo} and {@link dev.shelflife.stock.ExpiryRules} are plain Java
 * and decide everything; {@link dev.shelflife.stock.StockService} keeps the batches.
 */
package dev.shelflife.stock;
