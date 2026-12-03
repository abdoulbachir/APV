package org.apvgakasinay.donations.internal;

import java.util.List;

/**
 * The staff answers of money out (contract/openapi.yaml, Money administration). Never public.
 * Each record prints as its identifier only: a note, a reason or a name never reaches a log.
 */
public final class MoneyViews {

    private MoneyViews() {
    }

    public record StaffActor(String id, String displayName) {

        @Override
        public String toString() {
            return "StaffActor[" + id + "]";
        }
    }

    public record CaseMoney(String code, Long goal, long received, long delivered, long available, boolean hasShortfall, long surplus,
                            List<StaffDisbursement> disbursements, List<StaffTransfer> transfers) {

        @Override
        public String toString() {
            return "CaseMoney[" + code + "]";
        }
    }

    public record ProofInfo(String format, int width, int height, long bytes, String uploadedAt) {
    }

    public record MoneyCorrection(String id, long amount, String reason, String note, String at, StaffActor by) {

        @Override
        public String toString() {
            return "MoneyCorrection[" + id + "]";
        }
    }

    public record StaffDisbursement(String id, String caseCode, long amount, String deliveredOn, String method, String note, String recordedAt,
                                    StaffActor recordedBy, ProofInfo proof, List<MoneyCorrection> corrections, long standing) {

        @Override
        public String toString() {
            return "StaffDisbursement[" + id + "]";
        }
    }

    public record TransferReasons(String en, String fr) {

        @Override
        public String toString() {
            return "TransferReasons[not shown]";
        }
    }

    public record TransferReversal(String id, long amount, TransferReasons reason, String at, StaffActor by) {

        @Override
        public String toString() {
            return "TransferReversal[" + id + "]";
        }
    }

    public record StaffTransfer(String id, String fromCode, String toCode, long amount, String transferredOn, TransferReasons reason,
                                String recordedAt, StaffActor recordedBy, List<TransferReversal> reversals, long standing) {

        @Override
        public String toString() {
            return "StaffTransfer[" + id + "]";
        }
    }

    /** A stored proof, as it is served. */
    public record ProofFile(byte[] bytes, String format, String fileName) {

        @Override
        public String toString() {
            return "ProofFile[" + format + "]";
        }
    }
}
