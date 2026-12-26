package com.nhom30.cdn.node;

import com.google.gson.Gson;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Tiện ích mạng cho EdgeNode:
 * - Tự động lấy địa chỉ IPv4 LAN thật của máy (bỏ qua loopback và card ảo VMware/VirtualBox/Docker).
 * - Tự động dò địa chỉ IP Control Server trong mạng LAN qua UDP Broadcast trên cổng 9001.
 */
public final class NetworkUtil {

    public static final String DISCOVER_MAGIC = "CDN_DISCOVER_SERVER";
    private static final Gson GSON = new Gson();

    private NetworkUtil() {
    }

    /**
     * Lấy địa chỉ IPv4 LAN thật của máy hiện tại (ưu tiên card Wi-Fi/Ethernet đang có kết nối).
     */
    public static String detectLocalLanIp() {
        // Cách 1: Dựa vào bảng định tuyến của HĐH (không gửi gói tin ra ngoài) -> lấy chính xác card mạng đang hoạt động
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.connect(InetAddress.getByName("8.8.8.8"), 53);
            InetAddress local = socket.getLocalAddress();
            if (local instanceof Inet4Address && !local.isLoopbackAddress() && !local.isAnyLocalAddress()) {
                return local.getHostAddress();
            }
        } catch (Exception ignored) {
        }

        // Cách 2: Quét tất cả NetworkInterface, bỏ qua card ảo (VMware, VirtualBox, Docker, Hyper-V...)
        String fallbackSiteLocal = null;
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces != null && interfaces.hasMoreElements()) {
                NetworkInterface nif = interfaces.nextElement();
                if (!nif.isUp() || nif.isLoopback() || nif.isVirtual()) {
                    continue;
                }
                String nameLower = (nif.getName() + " " + nif.getDisplayName()).toLowerCase();
                boolean looksVirtual = nameLower.contains("vmware")
                        || nameLower.contains("virtual")
                        || nameLower.contains("vbox")
                        || nameLower.contains("docker")
                        || nameLower.contains("hyper-v")
                        || nameLower.contains("vethernet")
                        || nameLower.contains("wsl")
                        || nameLower.contains("loopback");

                Enumeration<InetAddress> addrs = nif.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress() && !addr.isLinkLocalAddress()) {
                        if (!looksVirtual && addr.isSiteLocalAddress()) {
                            return addr.getHostAddress();
                        }
                        if (fallbackSiteLocal == null && addr.isSiteLocalAddress()) {
                            fallbackSiteLocal = addr.getHostAddress();
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }

        if (fallbackSiteLocal != null) {
            return fallbackSiteLocal;
        }

        try {
            return InetAddress.getLocalHost().getHostAddress();
        } catch (Exception ignored) {
            return "127.0.0.1";
        }
    }

    /**
     * Tự động dò địa chỉ IP Control Server trong mạng LAN (hoặc trên cùng máy) bằng UDP Broadcast.
     * Nếu Server chưa bật lúc khởi động, fallback về IP LAN thật của chính máy hiện tại.
     */
    public static String discoverServerIp(int udpPort) {
        String localLanIp = detectLocalLanIp();
        Set<InetAddress> targets = new LinkedHashSet<>();

        try {
            targets.add(InetAddress.getByName("255.255.255.255"));
        } catch (Exception ignored) {
        }

        // Thu thập địa chỉ broadcast của từng subnet đang bật (VD: 192.168.1.255)
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces != null && interfaces.hasMoreElements()) {
                NetworkInterface nif = interfaces.nextElement();
                if (!nif.isUp() || nif.isLoopback()) {
                    continue;
                }
                for (InterfaceAddress ifAddr : nif.getInterfaceAddresses()) {
                    InetAddress broadcast = ifAddr.getBroadcast();
                    if (broadcast instanceof Inet4Address) {
                        targets.add(broadcast);
                    }
                }
            }
        } catch (Exception ignored) {
        }

        // Thêm IP LAN của chính máy hiện tại và loopback để hỗ trợ chạy cùng 1 máy
        try {
            targets.add(InetAddress.getByName(localLanIp));
            targets.add(InetAddress.getByName("127.0.0.1"));
        } catch (Exception ignored) {
        }

        byte[] probe = DISCOVER_MAGIC.getBytes(StandardCharsets.UTF_8);
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.setBroadcast(true);
            socket.setSoTimeout(2000);

            for (InetAddress target : targets) {
                try {
                    socket.send(new DatagramPacket(probe, probe.length, target, udpPort));
                } catch (Exception ignored) {
                }
            }

            byte[] buf = new byte[1024];
            DatagramPacket reply = new DatagramPacket(buf, buf.length);
            socket.receive(reply);
            String json = new String(reply.getData(), reply.getOffset(), reply.getLength(), StandardCharsets.UTF_8).trim();
            DiscoverReply parsed = GSON.fromJson(json, DiscoverReply.class);

            if (parsed != null && "DISCOVER_REPLY".equalsIgnoreCase(parsed.type)) {
                String senderIp = reply.getAddress().getHostAddress();
                // Nếu phản hồi đến từ 127.0.0.1 thì ưu tiên dùng serverIp LAN thật Server trả về
                if ("127.0.0.1".equals(senderIp) && parsed.serverIp != null && !parsed.serverIp.isBlank()) {
                    return parsed.serverIp;
                }
                return senderIp;
            }
        } catch (SocketTimeoutException e) {
            System.out.println("[NetworkUtil] Chưa thấy phản hồi UDP Discovery (Server có thể chưa bật) -> dùng IP máy hiện tại: " + localLanIp);
        } catch (Exception e) {
            System.err.println("[NetworkUtil] Lỗi dò Server LAN: " + e.getMessage());
        }

        return localLanIp;
    }

    private static class DiscoverReply {
        String type;
        String serverIp;
    }
}
