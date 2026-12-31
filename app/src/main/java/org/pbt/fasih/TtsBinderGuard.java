package org.pbt.fasih;

import android.media.AudioAttributes;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.text.TextUtils;

/**
 * Sits in front of the binder TextToSpeechService hands out, for one case only.
 *
 * <p>An app may ask for the accessibility stream the old way: {@code KEY_PARAM_STREAM =
 * STREAM_ACCESSIBILITY} with no audio attributes. Some versions of the framework turn that
 * number into {@code USAGE_ASSISTANCE_ACCESSIBILITY} themselves. Others (seen on Android 14 and 17) throw instead
 * ("STREAM_ACCESSIBILITY is not a legacy stream type that was used for audio playback") inside
 * TextToSpeechService, before the engine sees the text, and the whole app goes down. For such a
 * speak or playAudio request this adds the same attributes the framework used to build (usage
 * accessibility, content speech or sonification), so the sound stays on the accessibility volume.
 *
 * <p>Every other call, and any request whose layout is not exactly the expected one, is passed on
 * untouched. The call runs on the same thread, so Binder.getCallingUid() still names the caller.
 */
final class TtsBinderGuard extends Binder {

    private static final String DESCRIPTOR = "android.speech.tts.ITextToSpeechService";
    private static final int TRANSACTION_SPEAK = IBinder.FIRST_CALL_TRANSACTION;           // speak
    private static final int TRANSACTION_PLAY_AUDIO = IBinder.FIRST_CALL_TRANSACTION + 2;  // playAudio
    // TextToSpeech.Engine.KEY_PARAM_AUDIO_ATTRIBUTES (hidden constant) and KEY_PARAM_STREAM
    private static final String KEY_AUDIO_ATTRIBUTES = "audioAttributes";
    private static final String KEY_STREAM = android.speech.tts.TextToSpeech.Engine.KEY_PARAM_STREAM;
    private static final int STREAM_ACCESSIBILITY = 10;   // AudioManager.STREAM_ACCESSIBILITY (API 26)

    private final IBinder real;

    private TtsBinderGuard(IBinder real) {
        this.real = real;
    }

    /** The binder to return from onBind: the guard on Android 8 and later (where that stream exists), else the original. */
    static IBinder wrap(IBinder real) {
        if (real == null || real instanceof TtsBinderGuard || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return real;
        }
        return new TtsBinderGuard(real);
    }

    @Override
    protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (code == TRANSACTION_SPEAK || code == TRANSACTION_PLAY_AUDIO) {
            Parcel fixed = null;
            try {
                fixed = rewrite(code, data);
            } catch (Throwable ignored) {
                fixed = null;
            }
            if (fixed != null) {
                try {
                    return real.transact(code, fixed, reply, flags);
                } finally {
                    fixed.recycle();
                }
            }
            data.setDataPosition(0);
        }
        return real.transact(code, data, reply, flags);
    }

    /** A copy of the request with the attributes added, or null when it is to be passed on as it is. */
    private static Parcel rewrite(int code, Parcel data) {
        data.setDataPosition(0);
        data.enforceInterface(DESCRIPTOR);
        IBinder caller = data.readStrongBinder();
        CharSequence text = null;
        Uri uri = null;
        if (code == TRANSACTION_SPEAK) {
            if (data.readInt() != 0) {
                text = TextUtils.CHAR_SEQUENCE_CREATOR.createFromParcel(data);
            }
        } else if (data.readInt() != 0) {
            uri = Uri.CREATOR.createFromParcel(data);
        }
        int queueMode = data.readInt();
        Bundle params = data.readInt() != 0 ? Bundle.CREATOR.createFromParcel(data) : null;
        String utteranceId = data.readString();
        if (data.dataAvail() != 0 || params == null) {
            return null;                          // not the layout this was written for, or nothing to fix
        }
        params.setClassLoader(TtsBinderGuard.class.getClassLoader());
        if (params.get(KEY_AUDIO_ATTRIBUTES) != null
                || params.getInt(KEY_STREAM, AudioManager.STREAM_MUSIC) != STREAM_ACCESSIBILITY) {
            return null;
        }
        params.putParcelable(KEY_AUDIO_ATTRIBUTES, new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                .setContentType(code == TRANSACTION_SPEAK
                        ? AudioAttributes.CONTENT_TYPE_SPEECH : AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build());

        Parcel out = Parcel.obtain();
        try {
            out.writeInterfaceToken(DESCRIPTOR);
            out.writeStrongBinder(caller);
            if (code == TRANSACTION_SPEAK) {
                if (text != null) {
                    out.writeInt(1);
                    TextUtils.writeToParcel(text, out, 0);
                } else {
                    out.writeInt(0);
                }
            } else if (uri != null) {
                out.writeInt(1);
                uri.writeToParcel(out, 0);
            } else {
                out.writeInt(0);
            }
            out.writeInt(queueMode);
            out.writeInt(1);
            params.writeToParcel(out, 0);
            out.writeString(utteranceId);
            out.setDataPosition(0);
            return out;
        } catch (Throwable t) {
            out.recycle();
            return null;
        }
    }
}
