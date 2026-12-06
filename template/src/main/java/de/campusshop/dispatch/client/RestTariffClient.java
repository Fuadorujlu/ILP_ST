package de.campusshop.dispatch.client;

import de.campusshop.dispatch.dto.TariffResponse;
import de.campusshop.dispatch.mapper.ManifestMapper;
import de.campusshop.dispatch.model.Tariff;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import java.util.Optional;

/**
 * Calls the external tariff service ({@code GET {url}/tariffs/{tariffCode}}).
 *
 * <p>Base URL and timeouts are already set on the injected {@link RestClient} in
 * {@link de.campusshop.dispatch.config.TariffClientConfig}.
 *
 *
 */
@Component
@ConditionalOnProperty(name = "tariff-service.mode", havingValue = "rest", matchIfMissing = true)
public class RestTariffClient implements TariffClient {

    private static final Logger log = LoggerFactory.getLogger(RestTariffClient.class);

    private final RestClient restClient;
    private final ManifestMapper mapper;

    public RestTariffClient(RestClient tariffRestClient, ManifestMapper mapper) {
        this.restClient = tariffRestClient;
        this.mapper = mapper;
    }

    /**
     * Calls the tariff service and maps the JSON to the internal model. A {@code 404}, a timeout or
     * any other failure must end as an empty result, never as an exception.
     */
    @Override
    public Optional<Tariff> findTariff(String tariffCode) {
        try{
            TariffResponse tariffResponse = restClient.get().uri("/tariffs/{code}", tariffCode).retrieve().body(TariffResponse.class);
            if (tariffResponse == null) {
                return Optional.empty();
            }
            else{
                return Optional.of(mapper.toTariff(tariffResponse));
            }
        } catch (HttpClientErrorException.NotFound e){
            log.warn("{} NOT_FOUND", tariffCode);
            return Optional.empty();
        } catch (RestClientResponseException e){
            log.warn("{} HTTP_{}", tariffCode, e.getStatusCode().value());
            return Optional.empty();
        } catch (ResourceAccessException e){
            log.warn("{} TIMEOUT_OR_IO", tariffCode);
            return Optional.empty();
        } catch (RuntimeException e){
            log.warn("{} BAD_RESPONSE", tariffCode);
            return Optional.empty();
        }
    }
}
