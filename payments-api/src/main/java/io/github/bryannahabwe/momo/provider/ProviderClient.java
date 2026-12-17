package io.github.bryannahabwe.momo.provider;

import io.github.bryannahabwe.momo.payment.Direction;
import io.github.bryannahabwe.momo.payment.Payment;
import java.net.ConnectException;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
public class ProviderClient {

    private final RestClient http;

    ProviderClient(RestClient.Builder builder, ProviderProperties properties) {
        // java.net.http.HttpClient does not resend a POST after a connection failure.
        // The older HttpURLConnection does by default, which here could mean paying twice.
        var client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(properties.connectTimeout())
                .build();
        var requestFactory = new JdkClientHttpRequestFactory(client);
        requestFactory.setReadTimeout(properties.readTimeout());
        this.http = builder.baseUrl(properties.url().toString()).requestFactory(requestFactory).build();
    }

    /** Sends the payment once. There is no retry here and there must not be one around it. */
    public SubmitResult submit(Payment payment) {
        String path = payment.direction() == Direction.COLLECTION ? "/v1/collections" : "/v1/disbursements";
        try {
            http.post().uri(path)
                    .header("X-Reference-Id", payment.id().toString())
                    .body(Map.of(
                            "phoneNumber", payment.phoneNumber(),
                            "amount", payment.amount(),
                            "currency", payment.currency()))
                    .retrieve()
                    .toBodilessEntity();
            return new SubmitResult.Accepted();
        } catch (HttpClientErrorException e) {
            return isRefusal(e.getStatusCode())
                    ? new SubmitResult.NotProcessed("PROVIDER_REFUSED_" + e.getStatusCode().value())
                    : new SubmitResult.Unknown("HTTP " + e.getStatusCode().value());
        } catch (HttpServerErrorException e) {
            return new SubmitResult.Unknown("HTTP " + e.getStatusCode().value());
        } catch (ResourceAccessException e) {
            return neverConnected(e)
                    ? new SubmitResult.NotProcessed("PROVIDER_UNREACHABLE")
                    : new SubmitResult.Unknown("no answer");
        } catch (RestClientException e) {
            return new SubmitResult.Unknown("unusable answer");
        }
    }

    /** 408 says nothing about what happened, and 409 means the provider already has this reference. */
    private static boolean isRefusal(HttpStatusCode status) {
        return status.value() != 408 && status.value() != 409;
    }

    private static boolean neverConnected(ResourceAccessException e) {
        return e.getCause() instanceof ConnectException || e.getCause() instanceof HttpConnectTimeoutException;
    }

    /** Empty when the provider does not know the reference. Reads are safe to repeat. */
    public Optional<ProviderTransaction> find(UUID paymentId) {
        try {
            return Optional.ofNullable(http.get().uri("/v1/transactions/{id}", paymentId)
                    .retrieve()
                    .body(ProviderTransaction.class));
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        }
    }

    /** Every transaction that succeeded at the provider on a UTC day. */
    public List<ProviderTransaction> statement(LocalDate date) {
        return http.get().uri("/v1/statements/{date}", date)
                .retrieve()
                .requiredBody(new ParameterizedTypeReference<>() { });
    }
}
