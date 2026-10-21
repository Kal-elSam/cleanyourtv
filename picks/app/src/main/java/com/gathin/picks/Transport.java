package com.gathin.picks;

import java.io.IOException;
import java.util.Map;

public interface Transport {
    byte[] request(String method, String url, Map<String, String> headers, String body) throws IOException;
}
