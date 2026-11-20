package com.limelight.grid.assets;

import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.NvApp;

public final class LoaderTuple {
    public final ComputerDetails computer;
    public final NvApp app;

    public LoaderTuple(ComputerDetails computer, NvApp app) {
        this.computer = computer;
        this.app = app;
    }

    @Override
    public String toString() {
        return "(" + computer.uuid + ", " + app.getAppId() + ")";
    }
}
