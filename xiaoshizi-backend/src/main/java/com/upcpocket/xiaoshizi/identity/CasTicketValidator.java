package com.upcpocket.xiaoshizi.identity;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import javax.net.ssl.HttpsURLConnection;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.springframework.stereotype.Component;
import org.w3c.dom.Element;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

/** CAS protocol I/O and assertion decoding; flow state and session issuance live elsewhere. */
@Component
class CasTicketValidator {
    private static final String CAS_NAMESPACE = "http://www.yale.edu/tp/cas";
    private static final int MAX_ASSERTION_BYTES = 16 * 1024;
    private static final int VALIDATION_TIMEOUT_MS = 5000;

    String validatedSubject(URI validatorUri, String service, String ticket)
            throws IOException, ParserConfigurationException, SAXException {
        var validation = URI.create(validatorUri.toASCIIString() + "?service=" + URLEncoder.encode(service, StandardCharsets.UTF_8) + "&ticket=" + URLEncoder.encode(ticket, StandardCharsets.UTF_8));
        var connection = (HttpsURLConnection) validation.toURL().openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setUseCaches(false);
        connection.setConnectTimeout(VALIDATION_TIMEOUT_MS);
        connection.setReadTimeout(VALIDATION_TIMEOUT_MS);
        connection.setRequestProperty("Accept", "application/xml");
        try {
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) {
                throw new IOException("CAS validator unavailable");
            }
            long deadline = System.nanoTime() + Duration.ofMillis(VALIDATION_TIMEOUT_MS).toNanos();
            try (var response = connection.getInputStream(); var assertion = new ByteArrayOutputStream()) {
                var chunk = new byte[4096];
                int count;
                while ((count = response.read(chunk)) != -1) {
                    if (System.nanoTime() >= deadline || assertion.size() + count > MAX_ASSERTION_BYTES) {
                        throw new IOException("CAS validator response exceeded bounds");
                    }
                    assertion.write(chunk, 0, count);
                }
                return parseSubject(assertion.toByteArray());
            }
        } finally {
            connection.disconnect();
        }
    }

    static String parseSubject(byte[] xml) throws IOException, ParserConfigurationException, SAXException {
        var factory = DocumentBuilderFactory.newDefaultNSInstance();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        var builder = factory.newDocumentBuilder();
        builder.setErrorHandler(new DefaultHandler());

        var root = builder.parse(new ByteArrayInputStream(xml)).getDocumentElement();
        if (!isCasElement(root, "serviceResponse")) {
            throw new IOException("Invalid CAS assertion");
        }
        var success = singleCasChild(root, "authenticationSuccess");
        if (success == null || singleCasChild(root, "authenticationFailure") != null) {
            throw new IOException("CAS authentication failed");
        }
        var user = singleCasChild(success, "user");
        String subject = user == null ? "" : user.getTextContent();
        if (user == null || user.getElementsByTagName("*").getLength() != 0
                || subject.isBlank() || !subject.equals(subject.strip()) || subject.length() > 256
                || subject.chars().anyMatch(Character::isISOControl)) {
            throw new IOException("Missing or invalid CAS subject");
        }
        return subject;
    }

    private static Element singleCasChild(Element parent, String name) throws IOException {
        Element result = null;
        for (var child = parent.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child instanceof Element element && isCasElement(element, name)) {
                if (result != null) {
                    throw new IOException("Duplicate CAS assertion element");
                }
                result = element;
            }
        }
        return result;
    }

    private static boolean isCasElement(Element element, String name) {
        return CAS_NAMESPACE.equals(element.getNamespaceURI()) && name.equals(element.getLocalName());
    }
}
