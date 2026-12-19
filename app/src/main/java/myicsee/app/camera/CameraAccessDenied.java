package myicsee.app.camera;

import java.io.IOException;

/** Explicit HTTP or ONVIF rejection, kept distinct from LAN failures. */
public final class CameraAccessDenied extends IOException {
    CameraAccessDenied() { super("Camera denied access"); }
}
