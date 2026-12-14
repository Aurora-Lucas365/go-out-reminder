package com.gooutreminder.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class RestoreReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (GoOutService.wanted(context) && GoOutService.canRestore(context)) {
            GoOutService.start(context);
        }
    }
}
