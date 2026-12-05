public interface PaymentService {
    String charge(String customerId, long amountCents) throws PaymentException;
    void refund(String chargeId) throws PaymentException;
}
