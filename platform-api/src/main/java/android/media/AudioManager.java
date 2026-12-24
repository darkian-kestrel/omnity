package android.media;

/** The one call the shared settings make: the connected outputs. See android.content.Context. */
public class AudioManager {
    public static final int GET_DEVICES_OUTPUTS = 2;

    public AudioDeviceInfo[] getDevices(int flags) {
        return new AudioDeviceInfo[0];
    }
}
