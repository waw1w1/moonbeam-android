package com.limelight.binding.input.driver;

import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbInterface;

public abstract class AbstractController {

    private final int deviceId;
    private final int vendorId;
    private final int productId;

    private final UsbDriverListener listener;

    protected int buttonFlags, supportedButtonFlags;
    protected float leftTrigger, rightTrigger;
    protected float rightStickX, rightStickY;
    protected float leftStickX, leftStickY;
    protected short capabilities;
    protected byte type;

    public int getControllerId() {
        return deviceId;
    }

    public int getVendorId() {
        return vendorId;
    }

    public int getProductId() {
        return productId;
    }

    public int getSupportedButtonFlags() {
        return supportedButtonFlags;
    }

    public short getCapabilities() {
        return capabilities;
    }

    public byte getType() {
        return type;
    }

    protected static boolean matchesDevice(UsbDevice device, int[] vendors, int subclass, int protocol) {
        for (int vendor : vendors) {
            if (device.getVendorId() == vendor) {
                return device.getInterfaceCount() > 0 && matchesInterface(device.getInterface(0), subclass, protocol);
            }
        }
        return false;
    }

    protected static boolean matchesInterface(UsbInterface iface, int subclass, int protocol) {
        return iface.getInterfaceClass() == UsbConstants.USB_CLASS_VENDOR_SPEC &&
                iface.getInterfaceSubclass() == subclass && iface.getInterfaceProtocol() == protocol;
    }

    protected final void updateButtons(int mask, int pressed) {
        buttonFlags = (buttonFlags & ~mask) | (pressed & mask);
    }

    protected void reportInput() {
        listener.reportControllerState(deviceId, buttonFlags, leftStickX, leftStickY,
                rightStickX, rightStickY, leftTrigger, rightTrigger);
    }

    public abstract boolean start();
    public abstract void stop();

    public AbstractController(int deviceId, UsbDriverListener listener, int vendorId, int productId) {
        this.deviceId = deviceId;
        this.listener = listener;
        this.vendorId = vendorId;
        this.productId = productId;
    }

    public abstract void rumble(short lowFreqMotor, short highFreqMotor);

    public abstract void rumbleTriggers(short leftTrigger, short rightTrigger);

    protected void notifyDeviceRemoved() {
        listener.deviceRemoved(this);
    }

    protected void notifyDeviceAdded() {
        listener.deviceAdded(this);
    }
}
