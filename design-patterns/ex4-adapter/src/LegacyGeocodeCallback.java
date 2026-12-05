// DO NOT MODIFY - 2009 vendor callback interface
public interface LegacyGeocodeCallback {
    void onSuccess(int latMicroDegrees, int lonMicroDegrees);
    void onError(int statusCode, String message);
}
