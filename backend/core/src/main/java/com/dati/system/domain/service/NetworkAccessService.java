package com.dati.system.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.system.repository.NetworkAccessSettingsDAO;
import com.dati.system.repository.NetworkAccessSettingsPO;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.IDN;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

@Service
public class NetworkAccessService {
    public enum AccessScope { LOCAL, LAN, PUBLIC }
    public enum InterfaceKind { LOOPBACK, LAN, PUBLIC, CONTAINER, LINK_LOCAL }
    public record InterfaceAddress(String name, String address, InterfaceKind kind) {}
    public record Settings(String listenAddress, int listenPort, List<InterfaceAddress> interfaces,
                           String publicBaseUrl, AccessScope accessScope) {}

    private static final String SETTINGS_ID = "default";
    private final NetworkAccessSettingsDAO settingsDAO;
    private final String listenAddress;
    private final int listenPort;

    public NetworkAccessService(NetworkAccessSettingsDAO settingsDAO,
                                @Value("${server.address:0.0.0.0}") String listenAddress,
                                @Value("${server.port:8085}") int listenPort) {
        this.settingsDAO = settingsDAO;
        this.listenAddress = listenAddress;
        this.listenPort = listenPort;
    }

    public Settings get() {
        return describe(settingsDAO.findById(SETTINGS_ID).orElse(null));
    }

    public String publicBaseUrl() {
        return settingsDAO.findById(SETTINGS_ID).map(NetworkAccessSettingsPO::getPublicBaseUrl).orElse(null);
    }

    @Transactional
    public Settings save(String publicBaseUrl, AccessScope accessScope) {
        String origin = normalizeOrigin(publicBaseUrl);
        if (accessScope == null) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "access_scope");
        }
        NetworkAccessSettingsPO row = settingsDAO.findById(SETTINGS_ID).orElseGet(NetworkAccessSettingsPO::new);
        row.setPublicBaseUrl(origin);
        row.setAccessScope(accessScope);
        return describe(settingsDAO.save(row));
    }

    private Settings describe(NetworkAccessSettingsPO row) {
        return new Settings(listenAddress, listenPort, interfaces(), row == null ? null : row.getPublicBaseUrl(),
                row == null ? AccessScope.LOCAL : row.getAccessScope());
    }

    private static String normalizeOrigin(String input) {
        if (input == null || input.isBlank()) {
            return null;
        }
        try {
            URI uri = new URI(input.strip());
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            String authority = uri.getRawAuthority();
            if ((!scheme.equals("http") && !scheme.equals("https"))
                    || authority == null || authority.contains("@") || authority.endsWith(":")
                    || uri.getRawQuery() != null || uri.getRawFragment() != null
                    || (!uri.getRawPath().isEmpty() && !uri.getRawPath().equals("/"))) {
                throw invalidBaseUrl();
            }
            if (uri.getHost() == null) {
                int portSeparator = authority.indexOf(':');
                String domain = portSeparator < 0 ? authority : authority.substring(0, portSeparator);
                String port = portSeparator < 0 ? "" : authority.substring(portSeparator);
                if (hasIdnaDeviationCharacters(domain)) {
                    throw invalidBaseUrl();
                }
                String asciiDomain = IDN.toASCII(domain, IDN.USE_STD3_ASCII_RULES);
                uri = new URI(scheme + "://" + asciiDomain + port);
            }
            uri = uri.parseServerAuthority();
            if (uri.getHost() == null || uri.getHost().contains("%") || uri.getPort() == 0 || uri.getPort() > 65535) {
                throw invalidBaseUrl();
            }
            String origin = new URI(scheme, null, uri.getHost().toLowerCase(Locale.ROOT),
                    uri.getPort(), null, null, null).toASCIIString();
            if (origin.length() > 255) {
                throw invalidBaseUrl();
            }
            return origin;
        } catch (URISyntaxException | IllegalArgumentException e) {
            throw invalidBaseUrl();
        }
    }

    private static boolean hasIdnaDeviationCharacters(String domain) {
        return domain.chars().anyMatch(ch -> ch == 'ß' || ch == 'ς' || ch == '\u200C' || ch == '\u200D');
    }

    private static DatiException invalidBaseUrl() {
        return new DatiException(ErrorCode.INVALID_PARAMETER, "public_base_url");
    }

    private static List<InterfaceAddress> interfaces() {
        try {
            return NetworkInterface.networkInterfaces()
                    .flatMap(network -> network.inetAddresses().map(address -> describeAddress(network, address)))
                    .sorted(Comparator.comparing(InterfaceAddress::kind).thenComparing(InterfaceAddress::name)
                            .thenComparing(InterfaceAddress::address))
                    .toList();
        } catch (SocketException e) {
            return List.of();
        }
    }

    private static InterfaceAddress describeAddress(NetworkInterface network, InetAddress address) {
        String name = network.getName();
        return new InterfaceAddress(name, address.getHostAddress(), kindOf(name, address));
    }

    /**
     * Classifies one interface address. Private, carrier-grade NAT, benchmark (used by TUN proxies)
     * and IPv6 unique-local ranges count as LAN; any other unicast address is PUBLIC.
     */
    static InterfaceKind kindOf(String interfaceName, InetAddress address) {
        if (address.isLoopbackAddress()) return InterfaceKind.LOOPBACK;
        if (address.isLinkLocalAddress()) return InterfaceKind.LINK_LOCAL;
        if (interfaceName.matches("(?i)(docker.*|veth.*|br-.*|cni.*|flannel.*|cali.*|podman.*|virbr.*)")) {
            return InterfaceKind.CONTAINER;
        }
        return isPrivate(address) ? InterfaceKind.LAN : InterfaceKind.PUBLIC;
    }

    private static boolean isPrivate(InetAddress address) {
        byte[] bytes = address.getAddress();
        if (bytes.length == 16) return (bytes[0] & 0xfe) == 0xfc || address.isSiteLocalAddress();
        int first = bytes[0] & 0xff;
        int second = bytes[1] & 0xff;
        return address.isSiteLocalAddress()
                || first == 100 && second >= 64 && second <= 127
                || first == 198 && (second == 18 || second == 19);
    }
}
