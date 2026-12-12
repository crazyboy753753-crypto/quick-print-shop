package com.quickprint.shop;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

/** Pings /api/config so the owner knows the address is right. */
final class ConnectionCheck {

    private ConnectionCheck() {}

    static String test(String baseUrl) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(baseUrl + "/api/config");
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.setRequestProperty("Accept", "application/json");
            int code = conn.getResponseCode();
            if (code != 200) return "Could not connect (HTTP " + code + "). Check the address.";
            StringBuilder body = new StringBuilder();
            BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream(), "UTF-8"));
            String line;
            while ((line = reader.readLine()) != null) body.append(line);
            reader.close();
            JSONObject json = new JSONObject(body.toString());
            String name = json.optString("shopName", "");
            if (name.isEmpty()) return "This address is not a Quick Print Shop server.";
            return "OK — connected to " + name;
        } catch (Exception e) {
            return "Could not reach that address. Check the spelling and your internet.";
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}
