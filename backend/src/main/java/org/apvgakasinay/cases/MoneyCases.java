package org.apvgakasinay.cases;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import org.apvgakasinay.cases.internal.CaseRepository;
import org.apvgakasinay.cases.internal.CaseRepository.MoneyRow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Cases and the general fund as the money operations of the donations module see them
 * (contract/money-out.md), read and locked in that module's transaction.
 *
 * <p>Every lock here is on the case row, and a transfer takes its two in code order before its
 * first ledger entry (MO 13): every operation that locks two cases locks them in that order, so
 * none of them can wait for another in a circle. An operation never locks for update a case it
 * does not write.
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class MoneyCases {

    /** A case or the fund: what the money rules look at. Drafts and cases in review are returned too, for their 409. */
    public record MoneyCase(long id, String code, String kind, String status, Instant publishedAt, boolean withdrawn, String titleEn,
                            String titleFr, Long goalCents) {

        public boolean isFund() {
            return "fund".equals(kind);
        }

        /** Published: not a draft and not in review. The fund is always published. */
        public boolean published() {
            return !status.equals("draft") && !status.equals("in_review");
        }

        /** Never its texts (F3 of the M4 review). */
        @Override
        public String toString() {
            return "MoneyCase[" + code + "]";
        }
    }

    private static final String FOR_UPDATE = " for update of c";
    private static final String FOR_SHARE = " for share of c";

    private final CaseRepository repository;

    public MoneyCases(CaseRepository repository) {
        this.repository = repository;
    }

    /** The case with this canonical code, without a lock: for a read. */
    public Optional<MoneyCase> find(String code) {
        return repository.moneyByCode(code, "").map(MoneyCases::of);
    }

    public Optional<MoneyCase> byId(long id) {
        return repository.moneyById(id, "").map(MoneyCases::of);
    }

    /** The case, locked for update until the transaction ends: an operation that writes money on it. */
    public Optional<MoneyCase> lock(String code) {
        return repository.moneyByCode(code, FOR_UPDATE).map(MoneyCases::of);
    }

    public Optional<MoneyCase> lockById(long id) {
        return repository.moneyById(id, FOR_UPDATE).map(MoneyCases::of);
    }

    /** The case under a shared lock: a proof upload, against a withdrawal at the same moment (MO 13). */
    public Optional<MoneyCase> lockShared(long id) {
        return repository.moneyById(id, FOR_SHARE).map(MoneyCases::of);
    }

    /**
     * Locks the cases with these codes for update, one after the other in code order (MO 13), and
     * returns those that exist by code. A code that names no case is left out.
     */
    public Map<String, MoneyCase> lockInCodeOrder(Collection<String> codes) {
        Map<String, MoneyCase> locked = new LinkedHashMap<>();
        for (String code : new TreeSet<>(codes)) {
            lock(code).ifPresent(found -> locked.put(code, found));
        }
        return locked;
    }

    /** As {@link #lockInCodeOrder}, for cases known by their identifiers: their codes are read first, then locked in code order. */
    public Map<Long, MoneyCase> lockInCodeOrderById(Collection<Long> ids) {
        List<String> codes = new ArrayList<>();
        for (Long id : ids) {
            byId(id).ifPresent(found -> codes.add(found.code()));
        }
        Map<Long, MoneyCase> locked = new LinkedHashMap<>();
        lockInCodeOrder(codes).values().forEach(found -> locked.put(found.id(), found));
        return locked;
    }

    private static MoneyCase of(MoneyRow row) {
        return new MoneyCase(row.id(), row.code(), row.kind(), row.status(), row.publishedAt(), row.withdrawnAt() != null, row.titleEn(),
                row.titleFr(), row.goalCents());
    }
}
