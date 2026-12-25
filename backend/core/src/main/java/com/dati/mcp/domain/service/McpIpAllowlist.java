package com.dati.mcp.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Source-address allowlist of a published MCP service. Entries are IPv4 or IPv6 literals or CIDR blocks;
 * host names are never resolved.
 */
public final class McpIpAllowlist {

    private static final Pattern IPV4 = Pattern.compile("\\d{1,3}(\\.\\d{1,3}){3}");
    private static final Pattern IPV6 = Pattern.compile("[0-9A-Fa-f:.]*:[0-9A-Fa-f:.]*");

    private McpIpAllowlist() {
    }

    /** Trims entries and drops blank ones; any other entry that is not an IP literal or CIDR block is rejected. */
    public static List<String> normalize(List<String> entries) {
        List<String> normalized = new ArrayList<>();
        for (String entry : entries) {
            if (entry == null || entry.isBlank()) {
                continue;
            }
            String trimmed = entry.strip();
            if (block(trimmed) == null) {
                throw new DatiException(ErrorCode.MS_IP_ALLOWLIST_INVALID, trimmed);
            }
            normalized.add(trimmed);
        }
        return normalized;
    }

    /** The entries of a stored allowlist (one per line); empty when nothing is stored. */
    public static List<String> entries(String stored) {
        if (stored == null || stored.isBlank()) {
            return List.of();
        }
        return Arrays.stream(stored.split("\n")).map(String::strip).filter(line -> !line.isEmpty()).toList();
    }

    /** Whether {@code address} is an IPv4 or IPv6 literal. Host names are never resolved. */
    public static boolean isAddress(String address) {
        return address != null && literal(address) != null;
    }

    /** Whether {@code address} falls in any entry. An empty allowlist allows every address. */
    public static boolean allows(List<String> entries, String address) {
        if (entries.isEmpty()) {
            return true;
        }
        InetAddress client = literal(address);
        if (client == null) {
            return false;
        }
        for (String entry : entries) {
            Block block = block(entry);
            if (block != null && block.contains(client)) {
                return true;
            }
        }
        return false;
    }

    private static Block block(String entry) {
        int slash = entry.indexOf('/');
        InetAddress network = literal(slash < 0 ? entry : entry.substring(0, slash));
        if (network == null) {
            return null;
        }
        int bits = network.getAddress().length * 8;
        if (slash < 0) {
            return new Block(network.getAddress(), bits);
        }
        String prefix = entry.substring(slash + 1);
        if (!prefix.matches("\\d{1,3}")) {
            return null;
        }
        int length = Integer.parseInt(prefix);
        return length <= bits ? new Block(network.getAddress(), length) : null;
    }

    /** Parses an IP literal without any name lookup; null for anything else. */
    private static InetAddress literal(String text) {
        if (IPV4.matcher(text).matches()) {
            for (String octet : text.split("\\.")) {
                if (Integer.parseInt(octet) > 255) {
                    return null;
                }
            }
        } else if (!IPV6.matcher(text).matches()) {
            return null;
        }
        try {
            return InetAddress.getByName(text);
        } catch (UnknownHostException | IllegalArgumentException e) {
            return null;
        }
    }

    private record Block(byte[] network, int prefix) {

        boolean contains(InetAddress address) {
            byte[] candidate = address.getAddress();
            if (candidate.length != network.length) {
                return false;
            }
            int whole = prefix / 8;
            for (int i = 0; i < whole; i++) {
                if (candidate[i] != network[i]) {
                    return false;
                }
            }
            int rest = prefix % 8;
            if (rest == 0) {
                return true;
            }
            int mask = (0xFF << (8 - rest)) & 0xFF;
            return (candidate[whole] & mask) == (network[whole] & mask);
        }
    }
}
