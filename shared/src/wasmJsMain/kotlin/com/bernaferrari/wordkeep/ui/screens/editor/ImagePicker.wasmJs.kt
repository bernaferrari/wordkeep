package com.bernaferrari.wordkeep.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.bernaferrari.wordkeep.domain.service.PickedImage
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

@OptIn(ExperimentalWasmJsInterop::class)
private fun launchBrowserImagePicker(): Unit =
    js(
        """{
        if (typeof document === 'undefined') { return; }
        const input = document.createElement('input');
        input.type = 'file';
        input.accept = 'image/*';
        input.style.display = 'none';
        document.body.appendChild(input);
        let settled = false;
        const cleanup = () => {
            if (input.parentNode != null) input.remove();
        };
        const finish = (base64, fileName, mimeType) => {
            if (settled) return;
            settled = true;
            cleanup();
            try {
                if (base64 == null) {
                    globalThis.__wordkeepPickedImage = null;
                } else {
                    globalThis.__wordkeepPickedImage = { base64: base64, fileName: fileName, mimeType: mimeType };
                }
                if (typeof globalThis.__wordkeepImagePickedCallback === 'function') {
                    const cb = globalThis.__wordkeepImagePickedCallback;
                    globalThis.__wordkeepImagePickedCallback = null;
                    cb();
                }
            } catch (e) {}
        };
        input.addEventListener('change', () => {
            const file = input.files && input.files.length > 0 ? input.files[0] : null;
            if (file == null) {
                finish(null, null, null);
                return;
            }
            const reader = new FileReader();
            reader.onload = () => {
                try {
                    const bytes = new Uint8Array(reader.result);
                    let binary = '';
                    const chunk = 0x8000;
                    for (let i = 0; i < bytes.length; i += chunk) {
                        binary += String.fromCharCode.apply(null, bytes.subarray(i, Math.min(i + chunk, bytes.length)));
                    }
                    finish(btoa(binary), file.name || 'image.jpg', file.type || 'image/jpeg');
                } catch (e) {
                    finish(null, null, null);
                }
            };
            reader.onerror = () => finish(null, null, null);
            reader.readAsArrayBuffer(file);
        });
        input.addEventListener('cancel', () => finish(null, null, null));
        input.click();
        }"""
    )

@OptIn(ExperimentalWasmJsInterop::class)
private fun consumePickedImageBase64(): JsAny? =
    js(
        """{
        const value = globalThis.__wordkeepPickedImage || null;
        globalThis.__wordkeepPickedImage = null;
        return value;
        }"""
    )

@OptIn(ExperimentalWasmJsInterop::class)
private fun registerImagePickedCallback(callback: () -> Unit): Unit =
    js(
        """{
        globalThis.__wordkeepImagePickedCallback = callback;
        }"""
    )

@OptIn(ExperimentalWasmJsInterop::class)
private fun readPickedField(value: JsAny?, field: String): String? =
    js(
        """{
        if (value == null) return null;
        const fieldValue = value[field];
        return typeof fieldValue === 'string' ? fieldValue : null;
        }"""
    )

@OptIn(ExperimentalEncodingApi::class)
@Composable
actual fun rememberImagePickerLauncher(
    onImagePicked: (PickedImage?) -> Unit,
): () -> Unit {
    val currentOnImagePicked by rememberUpdatedState(onImagePicked)
    return remember {
        {
            registerImagePickedCallback {
                val picked = consumePickedImageBase64()
                val base64 = readPickedField(picked, "base64")
                if (base64 == null) {
                    currentOnImagePicked(null)
                } else {
                    val fileName = readPickedField(picked, "fileName") ?: "image.jpg"
                    val mimeType = readPickedField(picked, "mimeType") ?: "image/jpeg"
                    val data = runCatching { Base64.decode(base64) }.getOrNull()
                    currentOnImagePicked(data?.let { PickedImage(it, fileName, mimeType) })
                }
            }
            launchBrowserImagePicker()
        }
    }
}
