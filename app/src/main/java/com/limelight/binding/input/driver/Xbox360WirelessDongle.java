package com.limelight.binding.input.driver;

import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.view.InputDevice;

import com.limelight.LimeLog;

public class Xbox360WirelessDongle extends AbstractController {
    private final UsbDevice device;
    private final UsbDeviceConnection connection;

    private static final int XB360W_IFACE_SUBCLASS = 93;
    private static final int XB360W_IFACE_PROTOCOL = 129; // Wireless only

    private static final int[] SUPPORTED_VENDORS = {
            0x045e, // Microsoft
    };

    public static boolean canClaimDevice(UsbDevice device) {
        return matchesDevice(device, SUPPORTED_VENDORS, XB360W_IFACE_SUBCLASS, XB360W_IFACE_PROTOCOL);
    }

    public Xbox360WirelessDongle(UsbDevice device, UsbDeviceConnection connection, int deviceId, UsbDriverListener listener) {
        super(deviceId, listener, device.getVendorId(), device.getProductId());
        this.device = device;
        this.connection = connection;
    }

    private void sendLedCommandToEndpoint(UsbEndpoint endpoint, int controllerIndex) {
        byte[] commandBuffer = new byte[12];
        commandBuffer[2] = 0x08;
        commandBuffer[3] = (byte) (0x42 + controllerIndex % 4);

        int res = connection.bulkTransfer(endpoint, commandBuffer, commandBuffer.length, 3000);
        if (res != commandBuffer.length) {
            LimeLog.warning("LED set transfer failed: "+res);
        }
    }

    private void sendLedCommandToInterface(UsbInterface iface, int controllerIndex) {
        // Claim this interface to kick xpad off it (temporarily)
        if (!connection.claimInterface(iface, true)) {
            LimeLog.warning("Failed to claim interface: "+iface.getId());
            return;
        }

        // Find the out endpoint for this interface
        for (int i = 0; i < iface.getEndpointCount(); i++) {
            UsbEndpoint endpt = iface.getEndpoint(i);
            if (endpt.getDirection() == UsbConstants.USB_DIR_OUT) {
                // Send the LED command
                sendLedCommandToEndpoint(endpt, controllerIndex);
                break;
            }
        }

        // Release the interface to allow xpad to take over again
        connection.releaseInterface(iface);
    }

    @Override
    public boolean start() {
        int controllerIndex = 0;

        // On Android, there is a controller number associated with input devices.
        // We can use this to approximate the likely controller number. This won't
        // be completely accurate because there's no guarantee the order of interfaces
        // matches the order that devices were enumerated by xpad, but it's probably
        // better than nothing.
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice inputDev = InputDevice.getDevice(id);
            if (inputDev == null) {
                // Device was removed while looping
                continue;
            }

            // Newer xpad versions use a special product ID (0x02a1) for controllers
            // rather than copying the product ID of the dongle itself.
            if (inputDev.getVendorId() == device.getVendorId() &&
                    (inputDev.getProductId() == device.getProductId() ||
                            inputDev.getProductId() == 0x02a1) &&
                    inputDev.getControllerNumber() > 0) {
                controllerIndex = inputDev.getControllerNumber() - 1;
                break;
            }
        }

        // Send LED commands on the out endpoint of each interface. There is one interface
        // corresponding to each possible attached controller.
        for (int i = 0; i < device.getInterfaceCount(); i++) {
            UsbInterface iface = device.getInterface(i);

            // Skip the non-input interfaces
            if (!matchesInterface(iface, XB360W_IFACE_SUBCLASS, XB360W_IFACE_PROTOCOL)) {
                continue;
            }

            sendLedCommandToInterface(iface, controllerIndex++);
        }

        // "Fail" to give control back to the kernel driver
        return false;
    }

    @Override
    public void stop() {
        // Nothing to do
    }

    @Override
    public void rumble(short lowFreqMotor, short highFreqMotor) {
        // Unreachable.
    }

    @Override
    public void rumbleTriggers(short leftTrigger, short rightTrigger) {
        // Unreachable.
    }
}
