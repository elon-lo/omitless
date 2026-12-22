package com.yu.omitless.city.controller;

import com.yu.omitless.city.domain.vo.GeoCityVO;
import com.yu.omitless.city.service.GeoCityService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.http.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.DispatcherServletAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.ServletWebServerFactoryAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 验证城市列表经内嵌 Tomcat 返回时做 gzip 压缩
 *
 * @author elonlo
 * @since 0.1.0
 */
@SpringBootTest(classes = GeoCityCompressionTest.WebOnly.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GeoCityCompressionTest {
    /**
     * 本次测试启动的随机端口
     */
    @LocalServerPort
    private int port;

    @Test
    void cityListIsGzipCompressed() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/cities"))
                .header("Accept-Encoding", "gzip")
                .GET()
                .build();

        HttpResponse<byte[]> response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofByteArray());

        assertEquals(200, response.statusCode());
        assertEquals("gzip", response.headers().firstValue("Content-Encoding").orElse(null));
        assertEquals("public, max-age=86400", response.headers().firstValue("Cache-Control").orElse(null));
    }

    /**
     * 只包含 Web 自动配置与城市接口的最小应用
     */
    @SpringBootConfiguration
    @ImportAutoConfiguration({ServletWebServerFactoryAutoConfiguration.class, DispatcherServletAutoConfiguration.class,
            WebMvcAutoConfiguration.class, HttpMessageConvertersAutoConfiguration.class, JacksonAutoConfiguration.class})
    @Import(GeoCityController.class)
    static class WebOnly {

        /**
         * 返回足够多城市的服务替身, 响应体超过压缩的最小阈值
         */
        @Bean
        GeoCityService cityService() {
            GeoCityService service = mock(GeoCityService.class);
            List<GeoCityVO> cities = IntStream.range(0, 200).mapToObj(index -> {
                GeoCityVO city = new GeoCityVO();
                city.setCode(String.valueOf(110000 + index));
                city.setName("城市" + index);
                city.setLocationId(String.valueOf(101010100 + index));
                city.setProvinceName("省份");
                city.setPrefectureName("地区");
                return city;
            }).toList();
            when(service.listCities()).thenReturn(cities);
            return service;
        }
    }
}
