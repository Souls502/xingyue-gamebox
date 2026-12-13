package com.xingyue.gamebox;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.ByteArrayOutputStream;
import java.util.UUID;
import java.net.HttpURLConnection;
import java.net.URL;

public class CustomerServicePage {

    private static final String BASE = "https://4.wc3.tech";
    private static final int BG = Color.rgb(20, 15, 39);
    private static final int PURPLE = Color.rgb(126, 87, 194);
    private static final int TEXT = Color.rgb(240, 235, 255);
    private static final int MUTED = Color.rgb(170, 160, 195);

    private final Activity activity;
    private final UserAuth auth;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private Dialog dialog;
    private LinearLayout messageList;
    private ScrollView scrollView;
    private EditText input;
    private TextView statusText;
    private TextView imageButton;
    private static CustomerServicePage activePage;
    private static final int PICK_IMAGE_REQUEST = 7302;

    private String conversationId = "";
    private boolean busy = false;
    private boolean closed = false;
    private String lastMessageId = "";
    private final java.util.Set<String> renderedMessageIds = new java.util.HashSet<>();
    private View emptyStateView;

    private final Runnable pollTask = new Runnable() {
        @Override
        public void run() {
            if (closed || dialog == null || !dialog.isShowing()) {
                return;
            }
            loadMessages(false);
            handler.postDelayed(this, 5000);
        }
    };

    private CustomerServicePage(Activity activity, UserAuth auth) {
        this.activity = activity;
        this.auth = auth;
    }

    public static void open(Activity activity, UserAuth auth) {
        if (activity == null || auth == null || activity.isFinishing()) {
            return;
        }
        new CustomerServicePage(activity, auth).show();
    }

    private void show() {
        activePage = this;
        dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(14), dp(16), dp(12));
        root.setBackground(round(BG, 20));

        LinearLayout header = new LinearLayout(activity);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setOrientation(LinearLayout.HORIZONTAL);

        TextView title = text("联系客服", 20, TEXT, true);
        header.addView(title, new LinearLayout.LayoutParams(0, dp(42), 1));

        TextView close = text("✕", 22, MUTED, true);
        close.setGravity(Gravity.CENTER);
        close.setOnClickListener(v -> dialog.dismiss());
        header.addView(close, new LinearLayout.LayoutParams(dp(42), dp(42)));

        root.addView(header);

        statusText = text("正在连接客服…", 12, MUTED, false);
        statusText.setPadding(0, 0, 0, dp(8));
        root.addView(statusText);

        scrollView = new ScrollView(activity);
        scrollView.setFillViewport(true);
        scrollView.setBackground(round(Color.rgb(27, 21, 49), 14));

        messageList = new LinearLayout(activity);
        messageList.setOrientation(LinearLayout.VERTICAL);
        messageList.setPadding(dp(10), dp(12), dp(10), dp(12));

        scrollView.addView(messageList);
        LinearLayout.LayoutParams scrollParams =
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, 0, 1);
        scrollParams.topMargin = dp(4);
        scrollParams.bottomMargin = dp(10);
        root.addView(scrollView, scrollParams);

        LinearLayout bottom = new LinearLayout(activity);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setGravity(Gravity.CENTER_VERTICAL);

        imageButton = text("＋", 25, Color.WHITE, true);
        imageButton.setGravity(Gravity.CENTER);
        imageButton.setBackground(round(Color.rgb(74, 58, 108), 14));
        LinearLayout.LayoutParams imageButtonParams = new LinearLayout.LayoutParams(dp(48), dp(48));
        imageButtonParams.rightMargin = dp(7);
        bottom.addView(imageButton, imageButtonParams);
        imageButton.setOnClickListener(v -> pickImage());

        input = new EditText(activity);
        input.setTextColor(TEXT);
        input.setHintTextColor(MUTED);
        input.setHint("输入消息…");
        input.setTextSize(14);
        input.setMaxLines(4);
        input.setPadding(dp(12), dp(8), dp(12), dp(8));
        input.setBackground(round(Color.rgb(39, 31, 66), 16));

        bottom.addView(input, new LinearLayout.LayoutParams(0, dp(48), 1));

        TextView send = text("发送", 14, Color.WHITE, true);
        send.setGravity(Gravity.CENTER);
        send.setBackground(round(PURPLE, 14));

        LinearLayout.LayoutParams sendParams =
                new LinearLayout.LayoutParams(dp(64), dp(48));
        sendParams.leftMargin = dp(8);
        bottom.addView(send, sendParams);

        send.setOnClickListener(v -> sendMessage());

        root.addView(bottom);

        dialog.setContentView(root);
        dialog.setCancelable(true);
        dialog.setOnDismissListener(d -> {
            closed = true;
            if (activePage == this) activePage = null;
            handler.removeCallbacks(pollTask);
        });

        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.setLayout(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT);
            window.setSoftInputMode(
                    WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }

        dialog.show();

        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.setLayout(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT);
        }

        loadConversation();
    }

    private void loadConversation() {
        new Thread(() -> {
            try {
                JSONObject result = request(
                        "GET", "/support/v1/conversation", null);

                conversationId = result.optString("id", "");

                int unread = result.optInt("unread_count", 0);

                activity.runOnUiThread(() -> {
                    if (closed) return;

                    if (unread > 0) {
                        statusText.setText("客服有 " + unread + " 条未读回复");
                    } else {
                        statusText.setText("在线客服 · 文字消息");
                    }

                    loadMessages(true);
                                        handler.removeCallbacks(pollTask);
                    handler.postDelayed(pollTask, 5000);
                });

            } catch (Exception e) {
                activity.runOnUiThread(() -> {
                    if (!closed) {
                        statusText.setText("连接失败，请检查登录状态后重试");
                        addSystemMessage("暂时无法连接客服，请稍后重新打开。");
                    }
                });
            }
        }).start();
    }

    private void loadMessages(boolean force) {
        if (closed || conversationId.isEmpty()) return;
        if (busy && !force) return;

        busy = true;

        new Thread(() -> {
            try {
                                JSONArray finalMessages = requestArray(
                        "GET", "/support/v1/messages");

                activity.runOnUiThread(() -> {
                    if (closed) return;

                    int addedCount = 0;

                    for (int i = 0; i < finalMessages.length(); i++) {
                        JSONObject item = finalMessages.optJSONObject(i);
                        if (item == null) continue;

                        String id = item.optString("id", "");
                        if (!id.isEmpty() && renderedMessageIds.contains(id)) {
                            lastMessageId = id;
                            continue;
                        }

                        String role = item.optString("sender_role", "user");
                        String content = item.optString("content", "");
                        String type = item.optString("message_type", "text");
                        String imageKey = item.optString("image_key", "");

                        if (emptyStateView != null) {
                            messageList.removeView(emptyStateView);
                            emptyStateView = null;
                        }

                        addMessage(role, content, type, imageKey);
                        if (!id.isEmpty()) {
                            renderedMessageIds.add(id);
                            lastMessageId = id;
                        }
                        addedCount++;
                    }

                    if (finalMessages.length() == 0 && messageList.getChildCount() == 0) {
                        if (emptyStateView == null) {
                            TextView empty = text(
                                    "您好，有问题可以在这里留言，客服会尽快回复。",
                                    12, MUTED, false);
                            empty.setGravity(Gravity.CENTER);
                            empty.setPadding(dp(8), dp(10), dp(8), dp(10));
                            emptyStateView = empty;
                            messageList.addView(emptyStateView);
                        }
                    }

                    if (addedCount > 0) {
                        scrollToBottom();
                    }
                    statusText.setText("在线客服 · 文字消息");
                });

            } catch (Exception e) {
                activity.runOnUiThread(() -> {
                    if (!closed) {
                        statusText.setText("消息刷新失败，稍后自动重试");
                    }
                });
            } finally {
                busy = false;
            }
        }).start();
    }

    private void sendMessage() {
        if (busy) {
            Toast.makeText(activity, "正在处理，请稍候", Toast.LENGTH_SHORT).show();
            return;
        }

        String content = input.getText().toString().trim();

        if (content.isEmpty()) {
            Toast.makeText(activity, "请输入消息内容", Toast.LENGTH_SHORT).show();
            return;
        }

        if (content.length() > 2000) {
            Toast.makeText(activity, "消息不能超过 2000 字", Toast.LENGTH_SHORT).show();
            return;
        }

        if (conversationId.isEmpty()) {
            Toast.makeText(activity, "客服连接中，请稍后再发", Toast.LENGTH_SHORT).show();
            return;
        }

        busy = true;
        input.setEnabled(false);

        new Thread(() -> {
            try {
                JSONObject body = new JSONObject();
                body.put("content", content);

                request(
                        "POST",
                        "/support/v1/messages",
                        body);

                activity.runOnUiThread(() -> {
                    if (closed) return;
                    input.setText("");
                    input.setEnabled(true);
                    loadMessages(true);
                });

            } catch (Exception e) {
                activity.runOnUiThread(() -> {
                    if (closed) return;
                    input.setEnabled(true);
                    Toast.makeText(
                            activity,
                            "发送失败，请稍后重试",
                            Toast.LENGTH_SHORT).show();
                });
            } finally {
                busy = false;
            }
        }).start();
    }

    private JSONObject request(
            String method,
            String path,
            JSONObject body) throws Exception {

        String token = auth.getValidAccessToken();

        if (token == null || token.trim().isEmpty()) {
            throw new Exception("登录已失效");
        }

        HttpURLConnection connection = null;

        try {
            URL url = new URL(BASE + path);
            connection = (HttpURLConnection) url.openConnection();

            connection.setRequestMethod(method);
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(15000);
            connection.setRequestProperty(
                    "Authorization", "Bearer " + token);
            connection.setRequestProperty(
                    "Content-Type", "application/json; charset=UTF-8");
            connection.setRequestProperty(
                    "Accept", "application/json");

            if (body != null) {
                connection.setDoOutput(true);

                byte[] bytes = body.toString().getBytes("UTF-8");

                try (OutputStream output = connection.getOutputStream()) {
                    output.write(bytes);
                }
            }

            int code = connection.getResponseCode();

            InputStream stream = code >= 200 && code < 300
                    ? connection.getInputStream()
                    : connection.getErrorStream();

            String response = readStream(stream);

            if (code < 200 || code >= 300) {
                throw new Exception("HTTP " + code + ": " + response);
            }

            if (response == null || response.trim().isEmpty()) {
                return new JSONObject();
            }

            return new JSONObject(response);

        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

        private JSONArray requestArray(
            String method,
            String path) throws Exception {

        String token = auth.getValidAccessToken();

        if (token == null || token.trim().isEmpty()) {
            throw new Exception("登录已失效");
        }

        HttpURLConnection connection = null;

        try {
            URL url = new URL(BASE + path);
            connection = (HttpURLConnection) url.openConnection();

            connection.setRequestMethod(method);
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(15000);
            connection.setRequestProperty(
                    "Authorization", "Bearer " + token);
            connection.setRequestProperty(
                    "Accept", "application/json");

            int code = connection.getResponseCode();

            InputStream stream = code >= 200 && code < 300
                    ? connection.getInputStream()
                    : connection.getErrorStream();

            String response = readStream(stream);

            if (code < 200 || code >= 300) {
                throw new Exception("HTTP " + code + ": " + response);
            }

            return new JSONArray(response);

        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
        }

    private String readStream(InputStream stream) throws Exception {
        if (stream == null) return "";

        StringBuilder builder = new StringBuilder();

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(stream, "UTF-8"))) {

            String line;

            while ((line = reader.readLine()) != null) {
                builder.append(line);
            }
        }

        return builder.toString();
    }

    private void addMessage(String role, String content, String type, String imageKey) {
        boolean fromUser = "user".equalsIgnoreCase(role);
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setGravity(fromUser ? Gravity.RIGHT : Gravity.LEFT);
        row.setPadding(0, dp(4), 0, dp(4));

        if ("image".equalsIgnoreCase(type) && imageKey != null && !imageKey.isEmpty()) {
            ImageView image = new ImageView(activity);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setBackground(round(Color.rgb(49, 40, 76), 12));
            image.setClipToOutline(true);
            LinearLayout.LayoutParams imageParams = new LinearLayout.LayoutParams(dp(190), dp(150));
            image.setLayoutParams(imageParams);
            row.addView(image);
            loadMessageImage(imageKey, image);
        } else {
            TextView bubble = text(content, 14, TEXT, false);
            bubble.setPadding(dp(12), dp(9), dp(12), dp(9));
            bubble.setMaxWidth((int) (activity.getResources()
                    .getDisplayMetrics().widthPixels * 0.72f));
            bubble.setBackground(round(
                    fromUser ? Color.rgb(102, 70, 165) : Color.rgb(49, 40, 76), 16));
            row.addView(bubble);
        }
        messageList.addView(row);
    }

    public static void onActivityResult(Activity activity, int requestCode, int resultCode, Intent data) {
        CustomerServicePage page = activePage;
        if (requestCode == PICK_IMAGE_REQUEST && page != null &&
                page.activity == activity && resultCode == Activity.RESULT_OK &&
                data != null && data.getData() != null && !page.closed) {
            page.showImagePreview(data.getData());
        }
    }

    private void pickImage() {
        if (busy) {
            Toast.makeText(activity, "正在处理，请稍候", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.setType("image/*");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        try {
            activity.startActivityForResult(Intent.createChooser(intent, "选择客服图片"), PICK_IMAGE_REQUEST);
        } catch (Exception e) {
            Toast.makeText(activity, "无法打开相册", Toast.LENGTH_SHORT).show();
        }
    }

    private void showImagePreview(Uri uri) {
        try (InputStream in = activity.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new Exception("无法读取图片");
            Bitmap bitmap = BitmapFactory.decodeStream(in);
            if (bitmap == null) throw new Exception("图片格式无法识别");
            ImageView preview = new ImageView(activity);
            preview.setImageBitmap(bitmap);
            preview.setAdjustViewBounds(true);
            preview.setMaxHeight(dp(360));
            preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
            LinearLayout holder = new LinearLayout(activity);
            int pad = dp(12);
            holder.setPadding(pad, pad, pad, pad);
            holder.addView(preview, new LinearLayout.LayoutParams(-1, -2));
            new android.app.AlertDialog.Builder(activity)
                    .setTitle("发送图片预览")
                    .setView(holder)
                    .setPositiveButton("发送图片", (d, w) -> sendImage(uri))
                    .setNegativeButton("取消", null)
                    .show();
        } catch (Exception e) {
            Toast.makeText(activity, "图片预览失败，请重新选择", Toast.LENGTH_SHORT).show();
        }
    }

    private void sendImage(Uri uri) {
        if (busy || conversationId.isEmpty()) {
            Toast.makeText(activity, "客服连接中或正在处理，请稍后再试", Toast.LENGTH_SHORT).show();
            return;
        }
        busy = true;
        imageButton.setEnabled(false);
        new Thread(() -> {
            HttpURLConnection connection = null;
            try {
                byte[] bytes;
                try (InputStream in = activity.getContentResolver().openInputStream(uri);
                     ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                    if (in == null) throw new Exception("无法读取图片");
                    byte[] buffer = new byte[8192];
                    int total = 0, count;
                    while ((count = in.read(buffer)) != -1) {
                        total += count;
                        if (total > 5 * 1024 * 1024) throw new Exception("图片不能超过 5MB");
                        out.write(buffer, 0, count);
                    }
                    bytes = out.toByteArray();
                }
                String mime = activity.getContentResolver().getType(uri);
                if (mime == null || !(mime.equals("image/jpeg") || mime.equals("image/png") || mime.equals("image/webp"))) {
                    throw new Exception("仅支持 JPG、PNG、WEBP 图片");
                }
                String token = auth.getValidAccessToken();
                if (token == null || token.trim().isEmpty()) throw new Exception("登录已失效");
                String boundary = "----XingYue" + UUID.randomUUID().toString().replace("-", "");
                URL url = new URL(BASE + "/support/v1/messages/image");
                connection = (HttpURLConnection) url.openConnection();
                connection.setRequestMethod("POST");
                connection.setConnectTimeout(15000);
                connection.setReadTimeout(30000);
                connection.setDoOutput(true);
                connection.setRequestProperty("Authorization", "Bearer " + token);
                connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
                try (OutputStream out = connection.getOutputStream()) {
                    out.write(("--" + boundary + "\r\n" +
                            "Content-Disposition: form-data; name=\"file\"; filename=\"support-image\"\r\n" +
                            "Content-Type: " + mime + "\r\n\r\n").getBytes("UTF-8"));
                    out.write(bytes);
                    out.write(("\r\n--" + boundary + "--\r\n").getBytes("UTF-8"));
                }
                int code = connection.getResponseCode();
                InputStream responseStream = code >= 200 && code < 300
                        ? connection.getInputStream() : connection.getErrorStream();
                String response = readStream(responseStream);
                if (code < 200 || code >= 300) throw new Exception("HTTP " + code + "：" + response);
                activity.runOnUiThread(() -> {
                    if (!closed) {
                        Toast.makeText(activity, "图片发送成功", Toast.LENGTH_SHORT).show();
                        loadMessages(true);
                    }
                });
            } catch (Exception e) {
                String message = e.getMessage() == null ? "图片发送失败" : e.getMessage();
                activity.runOnUiThread(() -> {
                    if (!closed) Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
                });
            } finally {
                if (connection != null) connection.disconnect();
                busy = false;
                activity.runOnUiThread(() -> {
                    if (!closed && imageButton != null) imageButton.setEnabled(true);
                });
            }
        }).start();
    }

    private void loadMessageImage(String imageKey, ImageView target) {
        new Thread(() -> {
            HttpURLConnection connection = null;
            try {
                String token = auth.getValidAccessToken();
                if (token == null || token.trim().isEmpty()) return;
                URL url = new URL(BASE + "/support/v1/images/" + imageKey);
                connection = (HttpURLConnection) url.openConnection();
                connection.setRequestMethod("GET");
                connection.setConnectTimeout(15000);
                connection.setReadTimeout(20000);
                connection.setRequestProperty("Authorization", "Bearer " + token);
                if (connection.getResponseCode() != 200) return;
                byte[] bytes;
                try (InputStream in = connection.getInputStream();
                     ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                    byte[] buffer = new byte[8192];
                    int count;
                    while ((count = in.read(buffer)) != -1) {
                        if (out.size() + count > 5 * 1024 * 1024) throw new Exception("图片过大");
                        out.write(buffer, 0, count);
                    }
                    bytes = out.toByteArray();
                }
                Bitmap bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                if (bitmap != null) activity.runOnUiThread(() -> {
                    if (!closed && target.getParent() != null) {
                        target.setImageBitmap(bitmap);
                        target.setOnClickListener(v -> showFullImage(bitmap));
                    }
                });
            } catch (Exception ignored) {
            } finally {
                if (connection != null) connection.disconnect();
            }
        }).start();
    }

    private void showFullImage(Bitmap bitmap) {
        ImageView view = new ImageView(activity);
        view.setImageBitmap(bitmap);
        view.setAdjustViewBounds(true);
        view.setScaleType(ImageView.ScaleType.FIT_CENTER);
        Dialog full = new Dialog(activity);
        full.setContentView(view);
        full.show();
        Window window = full.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.black);
            window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
        }
        view.setOnClickListener(v -> full.dismiss());
    }

    private void addSystemMessage(String content) {
        TextView message = text(content, 12, MUTED, false);
        message.setGravity(Gravity.CENTER);
        message.setPadding(dp(8), dp(10), dp(8), dp(10));
        messageList.addView(message);
    }

    private void scrollToBottom() {
        scrollView.post(() -> scrollView.fullScroll(View.FOCUS_DOWN));
    }

    private TextView text(
            String value,
            int size,
            int color,
            boolean bold) {

        TextView view = new TextView(activity);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);

        if (bold) {
            view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        }

        return view;
    }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    private int dp(float value) {
        return (int) (value * activity.getResources()
                .getDisplayMetrics().density + 0.5f);
    }
                                                 }
