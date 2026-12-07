package com.limelight.computers;

import android.database.Cursor;

import com.limelight.LimeLog;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.ComputerDetails.AddressTuple;
import com.limelight.nvstream.http.NvHTTP;

import java.net.InetAddress;
import java.net.UnknownHostException;

/** Column order and address encoding changed with each version of the host database. */
final class LegacyDatabaseReader {
    private static final String ADDRESS_PREFIX = "ADDRESS_PREFIX__";

    static ComputerDetails read(Cursor row, int version) {
        ComputerDetails host = new ComputerDetails();
        host.uuid = row.getString(version == 1 ? 1 : 0);
        if (host.uuid == null) return null;
        host.name = row.getString(version == 1 ? 0 : 1);

        switch (version) {
            case 1:
                host.localAddress = readBlobAddress(row, 2);
                host.remoteAddress = readBlobAddress(row, 3);
                // Early clients stored manually added addresses in the remote column.
                host.manualAddress = host.remoteAddress;
                host.macAddress = row.getString(4);
                break;
            case 2:
                host.localAddress = new AddressTuple(row.getString(2), NvHTTP.DEFAULT_HTTP_PORT);
                host.remoteAddress = new AddressTuple(row.getString(3), NvHTTP.DEFAULT_HTTP_PORT);
                host.manualAddress = new AddressTuple(row.getString(4), NvHTTP.DEFAULT_HTTP_PORT);
                host.macAddress = row.getString(5);
                if (row.getColumnCount() >= 7) host.serverCert = ComputerDatabaseManager.readCertificate(row, 6);
                break;
            case 3:
                String[] addresses = row.getString(2).split(";", -1);
                host.localAddress = readAddress(addresses[0]);
                host.remoteAddress = readAddress(addresses[1]);
                host.manualAddress = readAddress(addresses[2]);
                host.ipv6Address = readAddress(addresses[3]);
                host.macAddress = row.getString(3);
                host.serverCert = ComputerDatabaseManager.readCertificate(row, 4);
                break;
            default:
                throw new IllegalArgumentException("Unknown database version: " + version);
        }
        return host;
    }

    private static AddressTuple readBlobAddress(Cursor row, int column) {
        if (row.isNull(column)) return null;
        try {
            String address = InetAddress.getByAddress(row.getBlob(column)).getHostAddress();
            return new AddressTuple(address, NvHTTP.DEFAULT_HTTP_PORT);
        } catch (UnknownHostException e) {
            // Later v1 databases prefixed string addresses to distinguish them from binary IPs.
            String value = row.getString(column);
            if (value.startsWith(ADDRESS_PREFIX)) {
                return new AddressTuple(value.substring(ADDRESS_PREFIX.length()), NvHTTP.DEFAULT_HTTP_PORT);
            }
            LimeLog.warning("DB: Corrupt legacy address in column " + column);
            return null;
        }
    }

    private static AddressTuple readAddress(String value) {
        if (value.isEmpty()) return null;
        String[] parts = value.split("_", -1);
        return new AddressTuple(parts[0], parts.length == 1 ? NvHTTP.DEFAULT_HTTP_PORT : Integer.parseInt(parts[1]));
    }
}
