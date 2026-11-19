package com.limelight.nvstream.http;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;
import org.xmlpull.v1.XmlPullParserFactory;

import java.io.IOException;
import java.io.StringReader;

final class SuperScreenResponse {
    private static XmlPullParser root(String xml) throws IOException, XmlPullParserException {
        XmlPullParser parser = XmlPullParserFactory.newInstance().newPullParser();
        parser.setInput(new StringReader(xml));
        parser.nextTag();
        parser.require(XmlPullParser.START_TAG, null, "root");
        return parser;
    }

    static boolean isSupported(String serverInfo) throws IOException, XmlPullParserException {
        XmlPullParser parser = root(serverInfo);
        for (int event = parser.next(); event != XmlPullParser.END_DOCUMENT; event = parser.next()) {
            if (event == XmlPullParser.START_TAG && parser.getDepth() == 2 &&
                    "SunshineSuperScreenVersion".equals(parser.getName())) {
                return "1".equals(parser.nextText().trim());
            }
        }
        return false;
    }

    static void checkStatus(String xml) throws IOException, XmlPullParserException {
        XmlPullParser parser = root(xml);
        String code = parser.getAttributeValue(null, "status_code");
        int status;
        try {
            status = Integer.parseInt(code);
        } catch (NumberFormatException e) {
            throw new IOException("Invalid Super Screen response status: " + code, e);
        }
        if (status != 200) {
            throw new HostHttpResponseException(status, parser.getAttributeValue(null, "status_message"));
        }
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            // Consume the whole document before accepting a successful reply.
        }
    }
}
