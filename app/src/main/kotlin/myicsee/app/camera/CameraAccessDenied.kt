package myicsee.app.camera

import java.io.IOException

/** An explicit HTTP or ONVIF rejection stays distinct from a LAN failure. */
class CameraAccessDenied internal constructor() : IOException("Camera denied access")
