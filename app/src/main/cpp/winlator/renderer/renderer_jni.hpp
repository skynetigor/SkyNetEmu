#pragma once

#include <atomic>
#include <jni.h>
#include <android/native_window_jni.h>
#include <android/asset_manager_jni.h>
#include <android/log.h>
#include <android/surface_control.h>

#include "../jni_names.h"

#define EGL_EGLEXT_PROTOTYPES
#define GL_GLEXT_PROTOTYPES

#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES2/gl2.h>
#include <GLES2/gl2ext.h>

#include <vulkan/vulkan.h>
#include <vulkan/vulkan_android.h>

#define HAL_PIXEL_FORMAT_BGRA_8888 5

#define LOAD_METHOD_ID(method, env, cls, member) \
    (method) = (env)->GetMethodID((cls), member);
    
#define LOAD_FIELD_ID(field, env, cls, member) \
    (field) = (env)->GetFieldID((cls), member);
    
class JNIXServer {
    public:
        jobject windowManager;
        jobject inputDeviceManager;
        jobject xserver;
        jobject xserverDisplayActivity;
        std::string displayDriver;
        float refreshRate;
        std::atomic_bool isShowFPS{false};
        
        JNIXServer() {}
        
        bool isDisplayX() {
            return displayDriver == "displayx";
        }
};

class JNICache {
    public: 
        JavaVM *vm;
        
        jclass xserverClass;
        jmethodID getDisplayDriver;
        jmethodID getRefreshRate;
        jfieldID windowManager;
        jfieldID inputDeviceManager;
        
        jclass inputDeviceManagerClass;
        jmethodID getPointWindow;
        
        jclass windowManagerClass;
        jfieldID rootWindow;
        
        jclass cursorClass;
        jmethodID cursorIsVisible;
        jfieldID cursorID;
        jfieldID cursorHotspotX;
        jfieldID cursorHotspotY;
        jfieldID cursorImage;
        
        jclass windowClass;
        jmethodID windowGetWidth;
        jmethodID windowGetHeight;
        jmethodID windowGetX;
        jmethodID windowGetY;
        jmethodID windowGetClassName;
        jmethodID windowGetContent;
        jmethodID windowIsInputOutput;
        jfieldID windowID;
        jfieldID windowAttributes;
        
        jclass windowAttributesClass;
        jmethodID windowAttributesIsEnabled;
        
        jclass drawableClass;
        jfieldID drawableID;
        jfieldID drawableAHB;
        jfieldID drawableStride;
        jfieldID drawableWidth;
        jfieldID drawableHeight;
        jfieldID drawableFormat;
        
        jclass gpuImageClass;
        jmethodID gpuImageGetStride;
        jfieldID gpuImageHardwareBufferPtr;
        jfieldID gpuImageFormat;
        
        jclass xserverDisplayActivityClass;
        jmethodID updateFrameRating;
        jmethodID isShowFPS;
        jfieldID performanceMode;
        jfieldID backPressure;
        jfieldID presentRR;
        jfieldID precisePresentation;
        jfieldID textureFilter;
        
        JNICache() {}
        
        JNIEnv *getEnv() {
            JNIEnv *env = nullptr;
            jint result = vm->GetEnv((void**)&env, JNI_VERSION_1_6);
            if (result == JNI_EDETACHED) {
                vm->AttachCurrentThread(&env, nullptr);
            }
            return env;
        }
        
        void detachEnv(JNIEnv *env) {
            // The JNIEnv belongs to the VM and is released by DetachCurrentThread; deleting it again
            // aborted the app (scudo: invalid chunk state) whenever a renderer thread stopped.
            vm->DetachCurrentThread();
        }
        
        void init (JavaVM *vm, JNIEnv *env) {
            this->vm = vm;
            
            jclass xServerClass = env->FindClass(SKY_JNI_CLASS_XSERVER);
            jclass windowClass = env->FindClass(SKY_JNI_CLASS_WINDOW);
            jclass windowAttributesClass = env->FindClass(SKY_JNI_CLASS_WINDOW_ATTRIBUTES);
            jclass windowManagerClass = env->FindClass(SKY_JNI_CLASS_WINDOW_MANAGER);
            jclass inputDeviceManagerClass = env->FindClass(SKY_JNI_CLASS_INPUT_DEVICE_MANAGER);
            jclass drawableClass = env->FindClass(SKY_JNI_CLASS_DRAWABLE);
            jclass cursorClass = env->FindClass(SKY_JNI_CLASS_CURSOR);
            jclass gpuImageClass = env->FindClass(SKY_JNI_CLASS_GPU_IMAGE);
            jclass xserverDisplayActivityClass = env->FindClass(SKY_JNI_CLASS_XSERVER_DISPLAY_ACTIVITY);
            
            LOAD_METHOD_ID(getDisplayDriver, env, xServerClass, SKY_JNI_METHOD_XSERVER__GET_DISPLAY_DRIVER);
            
            LOAD_FIELD_ID(inputDeviceManager, env, xServerClass, SKY_JNI_FIELD_XSERVER__INPUT_DEVICE_MANAGER);
            LOAD_METHOD_ID(getPointWindow, env, inputDeviceManagerClass, SKY_JNI_METHOD_INPUT_DEVICE_MANAGER__GET_POINT_WINDOW);
            
            LOAD_FIELD_ID(windowManager, env, xServerClass, SKY_JNI_FIELD_XSERVER__WINDOW_MANAGER);
            LOAD_FIELD_ID(rootWindow, env, windowManagerClass, SKY_JNI_FIELD_WINDOW_MANAGER__ROOT_WINDOW);
            
            LOAD_METHOD_ID(windowGetHeight, env, windowClass, SKY_JNI_METHOD_WINDOW__GET_HEIGHT);
            LOAD_METHOD_ID(windowGetWidth, env, windowClass, SKY_JNI_METHOD_WINDOW__GET_WIDTH);
            LOAD_METHOD_ID(windowGetX, env, windowClass, SKY_JNI_METHOD_WINDOW__GET_X);
            LOAD_METHOD_ID(windowGetY, env, windowClass, SKY_JNI_METHOD_WINDOW__GET_Y);
            LOAD_METHOD_ID(windowGetClassName, env, windowClass, SKY_JNI_METHOD_WINDOW__GET_CLASS_NAME);
            LOAD_METHOD_ID(windowIsInputOutput, env, windowClass, SKY_JNI_METHOD_WINDOW__IS_INPUT_OUTPUT);
            LOAD_METHOD_ID(windowAttributesIsEnabled, env, windowAttributesClass, SKY_JNI_METHOD_WINDOW_ATTRIBUTES__IS_ENABLED);
            LOAD_METHOD_ID(windowGetContent, env, windowClass, SKY_JNI_METHOD_WINDOW__GET_CONTENT);
            LOAD_FIELD_ID(windowID, env, windowClass, SKY_JNI_FIELD_WINDOW__ID);
            LOAD_FIELD_ID(windowAttributes, env, windowClass, SKY_JNI_FIELD_WINDOW__ATTRIBUTES);
            
            LOAD_FIELD_ID(drawableID, env, drawableClass, SKY_JNI_FIELD_DRAWABLE__ID);
            LOAD_FIELD_ID(drawableWidth, env, drawableClass, SKY_JNI_FIELD_DRAWABLE__WIDTH);
            LOAD_FIELD_ID(drawableHeight, env, drawableClass, SKY_JNI_FIELD_DRAWABLE__HEIGHT);
            LOAD_FIELD_ID(drawableAHB, env, drawableClass, SKY_JNI_FIELD_DRAWABLE__BACKING_AHB);
            LOAD_FIELD_ID(drawableStride, env, drawableClass, SKY_JNI_FIELD_DRAWABLE__STRIDE);
            LOAD_FIELD_ID(drawableFormat, env, drawableClass, SKY_JNI_FIELD_DRAWABLE__FORMAT);
            
            LOAD_METHOD_ID(cursorIsVisible, env, cursorClass, SKY_JNI_METHOD_CURSOR__IS_VISIBLE);
            LOAD_FIELD_ID(cursorID, env, cursorClass, SKY_JNI_FIELD_CURSOR__ID);
            LOAD_FIELD_ID(cursorHotspotX, env, cursorClass, SKY_JNI_FIELD_CURSOR__HOT_SPOT_X);
            LOAD_FIELD_ID(cursorHotspotY, env, cursorClass, SKY_JNI_FIELD_CURSOR__HOT_SPOT_Y);
            LOAD_FIELD_ID(cursorImage, env, cursorClass, SKY_JNI_FIELD_CURSOR__CURSOR_IMAGE);
            
            LOAD_METHOD_ID(gpuImageGetStride, env, gpuImageClass, SKY_JNI_METHOD_GPU_IMAGE__GET_STRIDE);
            LOAD_FIELD_ID(gpuImageHardwareBufferPtr, env, gpuImageClass, SKY_JNI_FIELD_GPU_IMAGE__HARDWARE_BUFFER_PTR);
            LOAD_FIELD_ID(gpuImageFormat, env, gpuImageClass, SKY_JNI_FIELD_GPU_IMAGE__FORMAT);
            
            LOAD_METHOD_ID(updateFrameRating, env, xserverDisplayActivityClass, SKY_JNI_METHOD_XSERVER_DISPLAY_ACTIVITY__UPDATE_FRAME_RATING);
            LOAD_METHOD_ID(isShowFPS, env, xserverDisplayActivityClass, SKY_JNI_METHOD_XSERVER_DISPLAY_ACTIVITY__IS_SHOW_FPS);
            LOAD_METHOD_ID(getRefreshRate, env, xserverDisplayActivityClass, SKY_JNI_METHOD_XSERVER_DISPLAY_ACTIVITY__GET_REFRESH_RATE);
            LOAD_FIELD_ID(performanceMode, env, xserverDisplayActivityClass, SKY_JNI_FIELD_XSERVER_DISPLAY_ACTIVITY__PERFORMANCE_MODE);
            LOAD_FIELD_ID(presentRR, env, xserverDisplayActivityClass, SKY_JNI_FIELD_XSERVER_DISPLAY_ACTIVITY__PRESENT_RR);
            LOAD_FIELD_ID(backPressure, env, xserverDisplayActivityClass, SKY_JNI_FIELD_XSERVER_DISPLAY_ACTIVITY__BACK_PRESSURE);
            LOAD_FIELD_ID(precisePresentation, env, xserverDisplayActivityClass, SKY_JNI_FIELD_XSERVER_DISPLAY_ACTIVITY__PRECISE_PRESENTATION);
            LOAD_FIELD_ID(textureFilter, env, xserverDisplayActivityClass, SKY_JNI_FIELD_XSERVER_DISPLAY_ACTIVITY__TEXTURE_FILTER);
            
            this->xserverClass = (jclass)env->NewGlobalRef(xServerClass);
            this->windowClass = (jclass)env->NewGlobalRef(windowClass);
            this->windowManagerClass = (jclass)env->NewGlobalRef(windowManagerClass);
            this->windowAttributesClass = (jclass)env->NewGlobalRef(windowAttributesClass);
            this->inputDeviceManagerClass = (jclass)env->NewGlobalRef(inputDeviceManagerClass);
            this->drawableClass = (jclass)env->NewGlobalRef(drawableClass);
            this->cursorClass = (jclass)env->NewGlobalRef(cursorClass);
            this->gpuImageClass = (jclass)env->NewGlobalRef(gpuImageClass);
            this->xserverDisplayActivityClass = (jclass)env->NewGlobalRef(xserverDisplayActivityClass);
        }
};
