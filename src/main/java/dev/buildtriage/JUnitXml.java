package dev.buildtriage;

import org.w3c.dom.Element;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;

final class JUnitXml {
    enum Outcome { PASSED, FAILED, SKIPPED }

    record TestCase(String id, Outcome outcome, String detail) { }

    static List<TestCase> parse(String xml) throws ParserConfigurationException, IOException, SAXException {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        var builder = factory.newDocumentBuilder();
        builder.setErrorHandler(new DefaultHandler());
        String content = xml.startsWith("\uFEFF") ? xml.substring(1) : xml;
        var tests = builder.parse(new InputSource(new StringReader(content))).getElementsByTagName("testcase");

        List<TestCase> result = new ArrayList<>();
        for (int index = 0; index < tests.getLength(); index++) {
            Element test = (Element) tests.item(index);
            String id = test.getAttribute("classname") + "#" + test.getAttribute("name");
            var failures = test.getElementsByTagName("failure");
            var errors = test.getElementsByTagName("error");
            Element issue = failures.getLength() > 0 ? (Element) failures.item(0) : (Element) errors.item(0);
            if (issue == null) {
                Outcome outcome = test.getElementsByTagName("skipped").getLength() > 0
                        ? Outcome.SKIPPED : Outcome.PASSED;
                result.add(new TestCase(id, outcome, ""));
            } else {
                String detail = issue.getAttribute("message");
                if (detail.isBlank()) {
                    detail = issue.getTextContent();
                }
                if (detail.isBlank()) {
                    detail = issue.getTagName();
                }
                result.add(new TestCase(id, Outcome.FAILED, detail));
            }
        }
        return result;
    }
}
