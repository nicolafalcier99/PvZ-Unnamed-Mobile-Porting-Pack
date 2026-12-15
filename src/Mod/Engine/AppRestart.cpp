#include "Mod/Engine/AppRestart.h"

#include "PvzpLib/PvzpDebug.h"

#if defined(__ANDROID__) && !defined(__TERMUX__)
#include <SDL3/SDL.h>
#include <jni.h>
#define PVZU_ANDROID_RESTART 1
#endif

namespace pvzu::engine {

bool RestartApp() {
#ifdef PVZU_ANDROID_RESTART
	JNIEnv* env = static_cast<JNIEnv*>(SDL_GetAndroidJNIEnv());
	jobject activity = static_cast<jobject>(SDL_GetAndroidActivity());
	if (!env || !activity)
		return false;
	bool ok = false;
	jclass cls = env->GetObjectClass(activity);
	jmethodID restart = cls ? env->GetMethodID(cls, "pvzuRestartApp", "()Z") : nullptr;
	if (restart)
		ok = env->CallBooleanMethod(activity, restart);
	if (env->ExceptionCheck()) {
		env->ExceptionClear();
		ok = false;
	}
	if (cls)
		env->DeleteLocalRef(cls);
	env->DeleteLocalRef(activity);
	if (!ok)
		PvzpLogLn("PVZU: app restart not available, asking the player to reopen");
	return ok;
#else
	return false;
#endif
}

}
