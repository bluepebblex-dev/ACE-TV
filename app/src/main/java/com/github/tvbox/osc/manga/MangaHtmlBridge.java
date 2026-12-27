package com.github.tvbox.osc.manga;

import org.json.JSONArray;
import org.json.JSONObject;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.select.Elements;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * venera_host.js 的 html 桥实现（jsoup）。
 * 桌面端未实现此桥，电视端补齐后可覆盖 HTML 抓取类漫画源。
 */
public final class MangaHtmlBridge {
    private final AtomicInteger docSeq = new AtomicInteger(1);
    private final AtomicInteger nodeSeq = new AtomicInteger(1);
    private final Map<Integer, Document> docs = new HashMap<>();
    private final Map<Integer, Map<Integer, Node>> nodes = new HashMap<>();

    public Object handle(JSONObject p) {
        String fn = p.optString("function", "");
        int docKey = p.optInt("key", 0);
        int nodeKey = p.optInt("doc", docKey);
        try {
            switch (fn) {
                case "parse": {
                    int key = docSeq.getAndIncrement();
                    docs.put(key, Jsoup.parse(p.optString("data", "")));
                    nodes.put(key, new HashMap<Integer, Node>());
                    return key;
                }
                case "dispose":
                    docs.remove(docKey);
                    nodes.remove(docKey);
                    return null;
                case "querySelector":
                    return reg(docKey, doc(docKey).selectFirst(p.optString("query", "")));
                case "querySelectorAll":
                    return regList(docKey, doc(docKey).select(p.optString("query", "")));
                case "getElementById":
                    return reg(docKey, doc(docKey).getElementById(p.optString("id", "")));
                case "dom_querySelector":
                    return reg(docKey, elem(docKey, nodeKey).selectFirst(p.optString("query", "")));
                case "dom_querySelectorAll":
                    return regList(docKey, elem(docKey, nodeKey).select(p.optString("query", "")));
                case "getText":
                    return elem(docKey, nodeKey).text();
                case "getAttributes": {
                    JSONObject o = new JSONObject();
                    Node n = node(docKey, nodeKey);
                    if (n instanceof Element) {
                        for (org.jsoup.nodes.Attribute a : ((Element) n).attributes()) {
                            o.put(a.getKey(), a.getValue());
                        }
                    }
                    return o;
                }
                case "getChildren": {
                    JSONArray a = new JSONArray();
                    Node n = node(docKey, nodeKey);
                    for (Node c : n.childNodes()) if (c instanceof Element) a.put(reg(docKey, c));
                    return a;
                }
                case "getNodes": {
                    JSONArray a = new JSONArray();
                    Node n = node(docKey, nodeKey);
                    for (Node c : n.childNodes()) a.put(reg(docKey, c));
                    return a;
                }
                case "getInnerHTML": {
                    Node n = node(docKey, nodeKey);
                    return n instanceof Element ? ((Element) n).html() : "";
                }
                case "getParent": {
                    Node n = node(docKey, nodeKey);
                    return reg(docKey, n.parent() instanceof Element ? n.parent() : null);
                }
                case "getClassNames": {
                    Node n = node(docKey, nodeKey);
                    JSONArray a = new JSONArray();
                    if (n instanceof Element) for (String s : ((Element) n).classNames()) a.put(s);
                    return a;
                }
                case "getId": {
                    Node n = node(docKey, nodeKey);
                    return n instanceof Element ? ((Element) n).id() : "";
                }
                case "getLocalName": {
                    Node n = node(docKey, nodeKey);
                    return n instanceof Element ? ((Element) n).tagName() : "";
                }
                case "getPreviousSibling": {
                    Node n = node(docKey, nodeKey);
                    return reg(docKey, n instanceof Element ? ((Element) n).previousElementSibling() : null);
                }
                case "getNextSibling": {
                    Node n = node(docKey, nodeKey);
                    return reg(docKey, n instanceof Element ? ((Element) n).nextElementSibling() : null);
                }
                case "node_text": {
                    Node n = node(docKey, nodeKey);
                    return n instanceof TextNode ? ((TextNode) n).getWholeText()
                            : (n instanceof Element ? ((Element) n).text() : "");
                }
                case "node_type": {
                    Node n = node(docKey, nodeKey);
                    return n instanceof TextNode ? 3 : (n instanceof Element ? 1 : 0);
                }
                case "node_toElement": {
                    Node n = node(docKey, nodeKey);
                    return reg(docKey, n instanceof Element ? n : null);
                }
                default:
                    return null;
            }
        } catch (Exception e) {
            return null;
        }
    }

    private Document doc(int docKey) throws Exception {
        Document d = docs.get(docKey);
        if (d == null) throw new IllegalStateException("html doc 不存在: " + docKey);
        return d;
    }

    private Node node(int docKey, int nodeKey) throws Exception {
        Node n = nodes.getOrDefault(docKey, new HashMap<Integer, Node>()).get(nodeKey);
        if (n == null) throw new IllegalStateException("html node 不存在: " + nodeKey);
        return n;
    }

    private Element elem(int docKey, int nodeKey) throws Exception {
        Node n = node(docKey, nodeKey);
        return n instanceof Element ? (Element) n : doc(docKey);
    }

    private Integer reg(int docKey, Node n) {
        if (n == null) return null;
        Map<Integer, Node> m = nodes.computeIfAbsent(docKey, k -> new HashMap<Integer, Node>());
        int key = nodeSeq.getAndIncrement();
        m.put(key, n);
        return key;
    }

    private JSONArray regList(int docKey, Elements list) {
        JSONArray a = new JSONArray();
        for (Element e : list) {
            Integer k = reg(docKey, e);
            if (k != null) a.put(k);
        }
        return a;
    }
}
