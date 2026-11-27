package com.example.viewshotrepro;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.SurfaceTexture;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.facebook.react.bridge.Promise;
import com.facebook.react.bridge.WritableMap;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

import fr.greweb.reactnativeviewshot.ViewShot;

/**
 * Minimal repro app exercising {@link ViewShot}'s {@code captureRef} path on a
 * share-card hierarchy containing a live {@link TextureView} with overlays:
 *
 * <ul>
 *   <li>An elevated badge added <em>before</em> the TextureView (tests {@code getZ()} order)</li>
 *   <li>A semi-transparent top-left overlay pill inside the TextureView</li>
 *   <li>A semi-transparent bottom banner straddling the bottom edge of the TextureView
 *       (tests clipping so the region outside the TextureView is not double-blended)</li>
 *   <li>Visibility modes: Visible ({@code alpha=1}), Hidden ({@code alpha=0} share card),
 *       and Occluded (covered by a sibling banner that must not appear in {@code captureRef})</li>
 * </ul>
 */
public class MainActivity extends Activity {

    private final Executor captureExecutor = Executors.newSingleThreadExecutor();

    private FrameLayout shareCard;
    private FrameLayout cardContent;
    private FrameLayout tvContainer;
    private TextView occluderBanner;
    private TextView statusText;
    private ImageView previewImage;
    private TextureView textureView;
    private boolean surfaceAvailable;
    private boolean autoCaptureTriggered;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        final ScrollView scroll = new ScrollView(this);
        final LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(24));
        root.setBackgroundColor(Color.parseColor("#F2F4F8"));
        scroll.addView(root);

        final TextView title = new TextView(this);
        title.setText("ViewShot captureRef() + TextureView Repro");
        title.setTextSize(18f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Color.parseColor("#111827"));
        root.addView(title);

        final TextView subtitle = new TextView(this);
        subtitle.setText(
                "Old ViewShot repaints the TextureView on top of all overlays.\n"
                        + "Fixed ViewShot preserves overlays in z-order (even at opacity: 0 or occluded).");
        subtitle.setTextSize(13f);
        subtitle.setTextColor(Color.parseColor("#4B5563"));
        subtitle.setPadding(0, dp(4), 0, dp(12));
        root.addView(subtitle);

        // Mode selector: Visible | opacity: 0 | Occluded | Offscreen
        final LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        modeRow.addView(modeButton("Visible", () -> setCardMode(1f, false, false, false, false)));
        modeRow.addView(modeButton("opacity: 0", () -> setCardMode(0f, false, false, false, false)));
        modeRow.addView(modeButton("Occluded", () -> setCardMode(1f, true, false, false, false)));
        modeRow.addView(modeButton("Offscreen", () -> setCardMode(1f, false, true, false, false)));
        root.addView(modeRow);

        // Second row: 3D Tilt (rotationY) | Overflow (native clipChildren=true container)
        final LinearLayout modeRow2 = new LinearLayout(this);
        modeRow2.setOrientation(LinearLayout.HORIZONTAL);
        modeRow2.addView(modeButton("3D Tilt", () -> setCardMode(1f, false, false, true, false)));
        modeRow2.addView(modeButton("Overflow", () -> setCardMode(1f, false, false, false, true)));
        root.addView(modeRow2);

        // Host container so we can place an occluding sibling over shareCard
        final FrameLayout cardHost = new FrameLayout(this);
        cardHost.setClipChildren(false);
        root.setClipChildren(false);
        final LinearLayout.LayoutParams hostLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(260));
        hostLp.topMargin = dp(12);
        cardHost.setLayoutParams(hostLp);
        cardHost.setBackgroundColor(Color.parseColor("#E5E7EB"));
        root.addView(cardHost);

        shareCard = buildShareCard();
        cardHost.addView(shareCard, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        occluderBanner = new TextView(this);
        occluderBanner.setText("OCCLUDING SIBLING VIEW\n(must NOT appear in captureRef)");
        occluderBanner.setGravity(Gravity.CENTER);
        occluderBanner.setTextColor(Color.WHITE);
        occluderBanner.setTypeface(Typeface.DEFAULT_BOLD);
        occluderBanner.setBackgroundColor(Color.parseColor("#DC2626"));
        occluderBanner.setVisibility(View.GONE);
        final FrameLayout.LayoutParams occLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        cardHost.addView(occluderBanner, occLp);

        // Apply initial-state modes BEFORE first layout/draw if requested via intent.
        final String autoMode = getIntent().getStringExtra("auto_mode");
        if ("opacity0_initial".equals(autoMode)) {
            shareCard.setAlpha(0f);
        } else if ("offscreen_initial".equals(autoMode)) {
            shareCard.setTranslationX(-dp(2000));
        } else if ("behind_initial".equals(autoMode)) {
            occluderBanner.setVisibility(View.VISIBLE);
        }

        // Capture button
        final Button captureBtn = new Button(this);
        captureBtn.setText("Capture Share Card via ViewShot.captureRef");
        final LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        btnLp.topMargin = dp(12);
        captureBtn.setLayoutParams(btnLp);
        captureBtn.setOnClickListener(v -> captureShareCard(null));
        root.addView(captureBtn);

        statusText = new TextView(this);
        statusText.setText("Waiting for TextureView surface...");
        statusText.setTextSize(13f);
        statusText.setTextColor(Color.parseColor("#1F2937"));
        statusText.setPadding(0, dp(8), 0, dp(8));
        root.addView(statusText);

        final TextView previewLabel = new TextView(this);
        previewLabel.setText("Captured PNG Output:");
        previewLabel.setTypeface(Typeface.DEFAULT_BOLD);
        previewLabel.setTextColor(Color.parseColor("#111827"));
        root.addView(previewLabel);

        previewImage = new ImageView(this);
        previewImage.setAdjustViewBounds(true);
        previewImage.setScaleType(ImageView.ScaleType.FIT_CENTER);
        previewImage.setBackgroundColor(Color.parseColor("#D1D5DB"));
        final LinearLayout.LayoutParams previewLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(260));
        previewLp.topMargin = dp(6);
        previewImage.setLayoutParams(previewLp);
        root.addView(previewImage);

        setContentView(scroll);

        // For *_initial modes, schedule capture even if onSurfaceTextureAvailable never fires.
        if (autoMode != null && autoMode.endsWith("_initial")
                && getIntent().getStringExtra("out_name") != null) {
            shareCard.postDelayed(this::runInitialAutoCapture, 1000);
        }
    }

    private FrameLayout buildShareCard() {
        final FrameLayout card = new FrameLayout(this);
        card.setClipChildren(false);
        card.setBackgroundColor(Color.WHITE);

        cardContent = new FrameLayout(this);
        cardContent.setClipChildren(false);
        card.addView(cardContent, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 1. Elevated badge added BEFORE the TextureView in child index order
        //    to verify getZ() / elevation ordering.
        final TextView elevatedBadge = new TextView(this);
        elevatedBadge.setText("ELEVATED (Z=8dp)");
        elevatedBadge.setTextColor(Color.WHITE);
        elevatedBadge.setTextSize(12f);
        elevatedBadge.setTypeface(Typeface.DEFAULT_BOLD);
        elevatedBadge.setBackgroundColor(Color.parseColor("#EA580C"));
        elevatedBadge.setPadding(dp(10), dp(6), dp(10), dp(6));
        elevatedBadge.setElevation(dp(8));
        final FrameLayout.LayoutParams elevLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        elevLp.setMargins(0, dp(12), dp(12), 0);
        cardContent.addView(elevatedBadge, elevLp);

        // 2. Native FrameLayout (default clipChildren=true) wrapping the live
        //    TextureView. In "Overflow" mode, tvContainer shrinks to 120dp while
        //    TextureView stays 200dp to verify clipChildren does not over-clip it.
        tvContainer = new FrameLayout(this);
        textureView = new TextureView(this);
        textureView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(@NonNull SurfaceTexture surface, int w, int h) {
                surfaceAvailable = true;
                drawMockMapToTextureView(textureView);
                statusText.setText("TextureView ready (" + w + "x" + h + "). Tap Capture.");
                maybeRunAutoCapture();
            }

            @Override
            public void onSurfaceTextureSizeChanged(@NonNull SurfaceTexture surface, int w, int h) {
                drawMockMapToTextureView(textureView);
            }

            @Override
            public boolean onSurfaceTextureDestroyed(@NonNull SurfaceTexture surface) {
                return true;
            }

            @Override
            public void onSurfaceTextureUpdated(@NonNull SurfaceTexture surface) {}
        });
        tvContainer.addView(textureView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(200), Gravity.TOP));
        cardContent.addView(tvContainer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(200), Gravity.TOP));

        // 3. Semi-transparent overlay pill drawn AFTER the TextureView
        final TextView overlayPill = new TextView(this);
        overlayPill.setText("5.2 km • OVERLAY PILL");
        overlayPill.setTextColor(Color.WHITE);
        overlayPill.setTextSize(13f);
        overlayPill.setTypeface(Typeface.DEFAULT_BOLD);
        overlayPill.setBackgroundColor(Color.argb(170, 0, 0, 0));
        overlayPill.setPadding(dp(12), dp(8), dp(12), dp(8));
        final FrameLayout.LayoutParams pillLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.START);
        pillLp.setMargins(dp(12), dp(12), 0, 0);
        cardContent.addView(overlayPill, pillLp);

        // 4. Semi-transparent banner straddling the TextureView's bottom edge
        //    (y = 175dp..235dp, where TextureView ends at 200dp) to check for
        //    double-blending outside the TextureView clip.
        final TextView straddleBanner = new TextView(this);
        straddleBanner.setText("STRADDLES EDGE (alpha 0.55 — check for uniform tint)");
        straddleBanner.setGravity(Gravity.CENTER);
        straddleBanner.setTextColor(Color.WHITE);
        straddleBanner.setTextSize(12f);
        straddleBanner.setTypeface(Typeface.DEFAULT_BOLD);
        straddleBanner.setBackgroundColor(Color.argb(140, 30, 64, 175));
        final FrameLayout.LayoutParams bannerLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(60), Gravity.TOP);
        bannerLp.topMargin = dp(175);
        bannerLp.leftMargin = dp(16);
        bannerLp.rightMargin = dp(16);
        cardContent.addView(straddleBanner, bannerLp);

        return card;
    }

    private void drawMockMapToTextureView(@NonNull TextureView tv) {
        final Canvas c = tv.lockCanvas();
        if (c == null) return;
        try {
            final int w = c.getWidth();
            final int h = c.getHeight();
            c.drawColor(Color.parseColor("#0F766E"));

            final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            gridPaint.setColor(Color.parseColor("#14B8A6"));
            gridPaint.setStrokeWidth(dp(1));
            final int step = dp(24);
            for (int x = 0; x < w; x += step) c.drawLine(x, 0, x, h, gridPaint);
            for (int y = 0; y < h; y += step) c.drawLine(0, y, w, y, gridPaint);

            final Paint routePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            routePaint.setColor(Color.parseColor("#FACC15"));
            routePaint.setStyle(Paint.Style.STROKE);
            routePaint.setStrokeWidth(dp(5));
            routePaint.setStrokeCap(Paint.Cap.ROUND);
            routePaint.setStrokeJoin(Paint.Join.ROUND);
            final Path route = new Path();
            route.moveTo(w * 0.12f, h * 0.78f);
            route.lineTo(w * 0.35f, h * 0.35f);
            route.lineTo(w * 0.62f, h * 0.65f);
            route.lineTo(w * 0.86f, h * 0.22f);
            c.drawPath(route, routePaint);

            final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            textPaint.setColor(Color.argb(210, 255, 255, 255));
            textPaint.setTextSize(dp(16));
            textPaint.setTypeface(Typeface.DEFAULT_BOLD);
            textPaint.setTextAlign(Paint.Align.CENTER);
            c.drawText("LIVE TEXTUREVIEW", w / 2f, h * 0.55f, textPaint);
        } finally {
            tv.unlockCanvasAndPost(c);
        }
    }

    private Button modeButton(String label, Runnable action) {
        final Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        b.setLayoutParams(lp);
        b.setOnClickListener(v -> action.run());
        return b;
    }

    private void setCardMode(
            float alpha,
            boolean occluded,
            boolean offscreen,
            boolean rotate3d,
            boolean overflow) {
        shareCard.setAlpha(alpha);
        shareCard.setTranslationX(offscreen ? -dp(2000) : 0f);
        occluderBanner.setVisibility(occluded ? View.VISIBLE : View.GONE);
        cardContent.setRotationY(rotate3d ? 45f : 0f);
        final ViewGroup.LayoutParams tvContainerLp = tvContainer.getLayoutParams();
        tvContainerLp.height = overflow ? dp(120) : dp(200);
        tvContainer.setLayoutParams(tvContainerLp);
        statusText.setText("Mode: alpha=" + alpha + ", occluded=" + occluded
                + ", offscreen=" + offscreen + ", rotate3d=" + rotate3d
                + ", overflow=" + overflow + ", surfaceAvailable=" + surfaceAvailable);
    }

    private void runInitialAutoCapture() {
        if (autoCaptureTriggered) return;
        final String outName = getIntent().getStringExtra("out_name");
        if (outName == null) return;
        autoCaptureTriggered = true;
        final File dir = getExternalFilesDir(null);
        captureShareCard(new File(dir != null ? dir : getCacheDir(), outName));
    }

    private void maybeRunAutoCapture() {
        if (autoCaptureTriggered) return;
        final String mode = getIntent().getStringExtra("auto_mode");
        final String outName = getIntent().getStringExtra("out_name");
        if (mode == null || outName == null || mode.endsWith("_initial")) return;
        autoCaptureTriggered = true;

        shareCard.postDelayed(() -> {
            if ("opacity0".equals(mode)) {
                setCardMode(0f, false, false, false, false);
            } else if ("occluded".equals(mode)) {
                setCardMode(1f, true, false, false, false);
            } else if ("offscreen".equals(mode)) {
                setCardMode(1f, false, true, false, false);
            } else if ("rotate3d".equals(mode)) {
                setCardMode(1f, false, false, true, false);
            } else if ("overflow".equals(mode)) {
                setCardMode(1f, false, false, false, true);
            } else {
                setCardMode(1f, false, false, false, false);
            }
            shareCard.postDelayed(() -> {
                final File dir = getExternalFilesDir(null);
                captureShareCard(new File(dir != null ? dir : getCacheDir(), outName));
            }, 300);
        }, 300);
    }

    private void captureShareCard(@Nullable File explicitOutFile) {
        final long startMs = System.currentTimeMillis();
        final File outFile;
        if (explicitOutFile != null) {
            outFile = explicitOutFile;
        } else {
            try {
                outFile = File.createTempFile("viewshot-repro-", ".png", getCacheDir());
            } catch (IOException e) {
                statusText.setText("Temp file error: " + e.getMessage());
                return;
            }
        }

        final Promise promise = new SimplePromise(
                uriString -> runOnUiThread(() -> {
                    final long elapsed = System.currentTimeMillis() - startMs;
                    final String path = Uri.parse(String.valueOf(uriString)).getPath();
                    final Bitmap bmp = path != null ? BitmapFactory.decodeFile(path) : null;
                    if (bmp != null) {
                        previewImage.setImageBitmap(bmp);
                        statusText.setText("Captured " + bmp.getWidth() + "x" + bmp.getHeight()
                                + " in " + elapsed + "ms (alpha=" + shareCard.getAlpha()
                                + ", tx=" + Math.round(shareCard.getTranslationX())
                                + ", occluded=" + (occluderBanner.getVisibility() == View.VISIBLE)
                                + ", surfaceReady=" + surfaceAvailable + ")");
                    } else {
                        statusText.setText("Resolved URI but failed to decode: " + uriString);
                    }
                }),
                err -> runOnUiThread(() -> statusText.setText("Capture failed: " + err))
        );

        // Invoke the real ViewShot.java captureRef path (tag != -1).
        final ViewShot shot = new ViewShot(
                1,
                "png",
                ViewShot.Formats.PNG,
                1.0,
                null,
                null,
                outFile,
                ViewShot.Results.TEMP_FILE,
                false,
                null,
                this,
                false,
                promise,
                captureExecutor
        );
        shot.execute((int tag) -> shareCard);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    /** Pure-Java Promise stub so we can invoke ViewShot without loading React Native JNI. */
    private static final class SimplePromise implements Promise {
        interface Consumer<T> { void accept(T value); }
        private final Consumer<Object> onResolve;
        private final Consumer<String> onReject;

        SimplePromise(Consumer<Object> onResolve, Consumer<String> onReject) {
            this.onResolve = onResolve;
            this.onReject = onReject;
        }

        @Override public void resolve(@Nullable Object value) { onResolve.accept(value); }
        @Override public void reject(String code, String message) { onReject.accept(code + ": " + message); }
        @Override public void reject(String code, Throwable throwable) { onReject.accept(code + ": " + throwable); }
        @Override public void reject(String code, String message, Throwable throwable) { onReject.accept(code + ": " + message); }
        @Override public void reject(Throwable throwable) { onReject.accept(String.valueOf(throwable)); }
        @Override public void reject(Throwable throwable, WritableMap userInfo) { onReject.accept(String.valueOf(throwable)); }
        @Override public void reject(String code, @NonNull WritableMap userInfo) { onReject.accept(code); }
        @Override public void reject(String code, Throwable throwable, WritableMap userInfo) { onReject.accept(code + ": " + throwable); }
        @Override public void reject(String code, String message, @NonNull WritableMap userInfo) { onReject.accept(code + ": " + message); }
        @Override public void reject(String code, String message, Throwable throwable, WritableMap userInfo) { onReject.accept(code + ": " + message); }
        @Override public void reject(String message) { onReject.accept(message); }
    }
}
