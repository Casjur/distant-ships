package io.github.casjur.distantships.server.record;

/**
 * What happened when everything was read again.
 *
 * @param found     the number of sub-levels in the files of Sable that are not loaded
 * @param forgotten the number of sub-levels that did not exist any more
 */
public record ReloadResult(int found, int forgotten) {}
