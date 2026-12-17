package com.quinyx.free.catalog;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/**
 * The fixed choices offered at sign-up: markets, industries and the collective agreements per market.
 * Kept in code for the prototype; move to a table when the lists need editing without a deploy.
 */
@Component
public class SignupCatalog {

    /** Market code for "my country isn't listed"; the user types the market name instead. */
    public static final String OTHER_MARKET = "OTHER";
    /** Agreement code for "no collective agreement applies". */
    public static final String NO_AGREEMENT = "NONE";
    /** Agreement code for "an agreement applies, but it isn't in the list". */
    public static final String UNLISTED_AGREEMENT = "UNLISTED";

    public record Option(String code, String label) {}

    public record Agreement(String code, String label, String industry) {}

    public record Market(String code, String name, List<Agreement> agreements) {}

    public static final List<Option> INDUSTRIES = List.of(
            new Option("RETAIL", "Retail"),
            new Option("HOSPITALITY", "Hospitality"),
            new Option("HEALTHCARE", "Healthcare and care"),
            new Option("LOGISTICS", "Logistics and warehousing"),
            new Option("OTHER", "Other"));

    public static final List<Market> MARKETS = List.of(
            new Market("SE", "Sweden", List.of(
                    new Agreement("SE_HANDELS", "Detaljhandelsavtalet (Handels)", "RETAIL"),
                    new Agreement("SE_LIVS", "Livsmedelsavtalet (Livs)", "RETAIL"),
                    new Agreement("SE_HRF", "Gröna riksavtalet (Visita / HRF)", "HOSPITALITY"))),
            new Market("NO", "Norway", List.of(
                    new Agreement("NO_BUTIKK", "Butikkoverenskomsten (Virke / HK)", "RETAIL"),
                    new Agreement("NO_REISELIV", "Riksavtalen hotell og restaurant (NHO Reiseliv / Fellesforbundet)", "HOSPITALITY"))),
            new Market("DK", "Denmark", List.of(
                    new Agreement("DK_DETAIL", "Detailoverenskomsten (Dansk Erhverv / HK)", "RETAIL"),
                    new Agreement("DK_HORESTA", "Hotel- og restaurationsoverenskomsten (HORESTA / 3F)", "HOSPITALITY"))),
            new Market("FI", "Finland", List.of(
                    new Agreement("FI_KAUPPA", "Kaupan työehtosopimus (PAM / Kaupan liitto)", "RETAIL"),
                    new Agreement("FI_MARA", "Matkailu- ja ravintola-alan TES (MaRa / PAM)", "HOSPITALITY"))),
            new Market("DE", "Germany", List.of(
                    new Agreement("DE_EINZELHANDEL", "Tarifvertrag Einzelhandel (ver.di / HDE)", "RETAIL"),
                    new Agreement("DE_GASTGEWERBE", "Tarifvertrag Gastgewerbe (NGG / DEHOGA)", "HOSPITALITY"))),
            new Market("NL", "Netherlands", List.of(
                    new Agreement("NL_RETAIL", "Cao Retail Non-Food", "RETAIL"),
                    new Agreement("NL_HORECA", "Cao Horeca", "HOSPITALITY"))),
            new Market("GB", "United Kingdom", List.of()));

    public List<Market> markets() {
        return MARKETS;
    }

    public List<Option> industries() {
        return INDUSTRIES;
    }

    public Optional<Market> market(String code) {
        return MARKETS.stream().filter(m -> m.code().equals(code)).findFirst();
    }

    public boolean isKnownMarket(String code) {
        return OTHER_MARKET.equals(code) || market(code).isPresent();
    }

    public boolean isKnownIndustry(String code) {
        return INDUSTRIES.stream().anyMatch(i -> i.code().equals(code));
    }

    /** An agreement is valid when it belongs to the chosen market, or is one of the two generic answers. */
    public boolean isAgreementValidFor(String marketCode, String agreementCode) {
        if (NO_AGREEMENT.equals(agreementCode) || UNLISTED_AGREEMENT.equals(agreementCode)) {
            return true;
        }
        return market(marketCode)
                .map(m -> m.agreements().stream().anyMatch(a -> a.code().equals(agreementCode)))
                .orElse(false);
    }
}
