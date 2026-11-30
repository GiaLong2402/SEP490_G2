package com.hbsisms.feature.system;

import com.hbsisms.feature.customer.Customer;
import com.hbsisms.feature.customer.CustomerRepository;
import com.hbsisms.feature.sales.SalesRequest;
import com.hbsisms.feature.user.AppUser;
import org.springframework.stereotype.Service;

/** Chuông portal khách gắn yêu cầu bán hàng ({@code /yeu-cau/...}). */
@Service
public class CustomerRequestNotifier {

    private final CustomerRepository customerRepository;
    private final NotificationService notificationService;

    public CustomerRequestNotifier(
            CustomerRepository customerRepository, NotificationService notificationService) {
        this.customerRepository = customerRepository;
        this.notificationService = notificationService;
    }

    public void notify(SalesRequest request, String type, String title, String body) {
        if (request == null) {
            return;
        }
        Customer customer = request.getCustomer();
        if (customer == null || customer.getId() == null) {
            return;
        }
        Customer withAccount = customerRepository.findWithAccountById(customer.getId()).orElse(customer);
        AppUser account = withAccount.getAccountUser();
        if (account == null || !account.isActive()) {
            return;
        }
        String code = request.getCode() == null ? "" : request.getCode();
        String link = code.isBlank() ? "/don-hang" : "/yeu-cau/" + code;
        notificationService.notifyUser(account, type, title, body, link);
    }
}
