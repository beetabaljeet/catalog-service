package com.ecommerce.catalogservice.search;

import com.ecommerce.catalogservice.TestData;
import com.ecommerce.catalogservice.model.PageResponse;
import com.ecommerce.catalogservice.model.ProductResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class ProductSearchIndexTest {

    private MockRestServiceServer server;
    private ProductSearchIndex index;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://opensearch:9200");
        server = MockRestServiceServer.bindTo(builder).build();
        index = new ProductSearchIndex(builder.build(), new ObjectMapper(), TestData.properties());
    }

    @Test
    void searchSendsAFilteredMultiMatchAndReadsTheHits() {
        server.expect(requestTo("http://opensearch:9200/catalog-items/_search"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.from").value(20))
                .andExpect(jsonPath("$.size").value(10))
                .andExpect(jsonPath("$.query.bool.must[0].multi_match.query").value("wheat"))
                .andExpect(jsonPath("$.query.bool.filter[0].term.active").value(true))
                .andExpect(jsonPath("$.query.bool.filter[1].term.category").value("cereal"))
                .andRespond(withSuccess("""
                        {"hits":{"total":{"value":21},"hits":[{"_id":"weetabix","_source":
                        {"id":"weetabix","title":"Weetabix","description":"Wholegrain wheat biscuits",
                         "category":"cereal","price":9.98,"active":true,"version":3}}]}}""", MediaType.APPLICATION_JSON));

        PageResponse<ProductResponse> page = index.search("wheat", "Cereal", 2, 10);

        assertThat(page.totalElements()).isEqualTo(21);
        assertThat(page.totalPages()).isEqualTo(3);
        assertThat(page.content()).singleElement().satisfies(p -> {
            assertThat(p.id()).isEqualTo("weetabix");
            assertThat(p.price()).isEqualByComparingTo(new BigDecimal("9.98"));
        });
        server.verify();
    }

    @Test
    void blankQueryListsEverythingByTitle() {
        server.expect(requestTo("http://opensearch:9200/catalog-items/_search"))
                .andExpect(jsonPath("$.query.bool.must[0].match_all").exists())
                .andExpect(jsonPath("$.sort[0]['title.raw']").value("asc"))
                .andRespond(withSuccess("{\"hits\":{\"total\":{\"value\":0},\"hits\":[]}}", MediaType.APPLICATION_JSON));

        assertThat(index.search(null, null, 0, 20).content()).isEmpty();
        server.verify();
    }

    @Test
    void anErrorFromOpenSearchMeansSearchIsUnavailable() {
        server.expect(requestTo("http://opensearch:9200/catalog-items/_search")).andRespond(withServerError());

        assertThatThrownBy(() -> index.search("wheat", null, 0, 20)).isInstanceOf(SearchUnavailableException.class);
    }

    @Test
    void createsTheIndexWithItsMappingOnlyWhenMissing() {
        server.expect(requestTo("http://opensearch:9200/catalog-items")).andExpect(method(HttpMethod.HEAD))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));
        server.expect(requestTo("http://opensearch:9200/catalog-items")).andExpect(method(HttpMethod.PUT))
                .andExpect(jsonPath("$.mappings.properties.category.type").value("keyword"))
                .andRespond(withSuccess());
        server.expect(requestTo("http://opensearch:9200/catalog-items")).andExpect(method(HttpMethod.HEAD))
                .andRespond(withSuccess());

        assertThat(index.createIndexIfMissing()).isTrue();
        assertThat(index.createIndexIfMissing()).isFalse();
        server.verify();
    }

    @Test
    void upsertsOneDocumentAndBulkIndexesMany() {
        ProductResponse weetabix = ProductResponse.from(TestData.item("weetabix", "9.98", 3));
        ProductResponse cornflakes = ProductResponse.from(TestData.item("cornflakes", "2.52", 100));
        server.expect(requestTo("http://opensearch:9200/catalog-items/_doc/weetabix")).andExpect(method(HttpMethod.PUT))
                .andExpect(jsonPath("$.title").value("Weetabix"))
                .andRespond(withSuccess());
        server.expect(requestTo("http://opensearch:9200/_bulk")).andExpect(method(HttpMethod.POST))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("{\"index\":{\"_index\":\"catalog-items\",\"_id\":\"cornflakes\"}}")))
                .andRespond(withSuccess("{\"errors\":false,\"items\":[]}", MediaType.APPLICATION_JSON));

        index.upsert(weetabix);
        index.upsertAll(List.of(weetabix, cornflakes));
        server.verify();
    }

    @Test
    void turnedOffIndexIsNeverCalled() {
        ProductSearchIndex off = new ProductSearchIndex(RestClient.create(), new ObjectMapper(), TestData.properties(false));

        assertThat(off.enabled()).isFalse();
        assertThatThrownBy(() -> off.search("x", null, 0, 20)).isInstanceOf(SearchUnavailableException.class);
    }
}
