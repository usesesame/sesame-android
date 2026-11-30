package app.usesesame.android.journey;

import android.app.assist.AssistStructure;
import android.os.CancellationSignal;
import android.service.autofill.AutofillService;
import android.service.autofill.FillCallback;
import android.service.autofill.FillContext;
import android.service.autofill.FillRequest;
import android.service.autofill.SaveCallback;
import android.service.autofill.SaveRequest;
import android.util.Log;
import java.util.List;

public final class RecordingAutofillService extends AutofillService {
    public static final String TAG = "SesameAutofillRecorder";

    @Override
    public void onFillRequest(FillRequest request, CancellationSignal cancellationSignal, FillCallback callback) {
        Log.i(TAG, "fill " + requester(request.getFillContexts()));
        callback.onSuccess(null);
    }

    @Override
    public void onSaveRequest(SaveRequest request, SaveCallback callback) {
        Log.i(TAG, "save " + requester(request.getFillContexts()));
        callback.onSuccess();
    }

    private static String requester(List<FillContext> contexts) {
        if (contexts.isEmpty()) return "unknown";
        AssistStructure structure = contexts.get(contexts.size() - 1).getStructure();
        return structure.getActivityComponent() == null ? "unknown" : structure.getActivityComponent().getPackageName();
    }
}
