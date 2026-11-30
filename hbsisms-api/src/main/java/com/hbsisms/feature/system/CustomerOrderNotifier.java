package com.hbsisms.feature.system;

import com.hbsisms.feature.customer.Customer;
import com.hbsisms.feature.customer.CustomerRepository;
import com.hbsisms.feature.sales.SalesOrder;
import com.hbsisms.feature.user.AppUser;
import org.springframework.stereotype.Service;

/**
 * Chuông portal khách gắn đơn hàng. Chỉ gửi khi khách có tài khoản portal đang hoạt động.
 */
@Service
public class CustomerOrderNotifier {

    private final CustomerRepository customerRepository;
    private final NotificationService notificationService;

    public CustomerOrderNotifier(
            CustomerRepository customerRepository, NotificationService notificationService) {
        this.customerRepository = customerRepository;
        this.notificationService = notificationService;
    }

    public void notify(SalesOrder order, String type, String title, String body) {
        if (order == null) {
            return;
        }
        Customer customer = order.getCustomer();
        if (customer == null || customer.getId() == null) {
            return;
        }
        Customer withAccount = customerRepository.findWithAccountById(customer.getId()).orElse(customer);
        AppUser account = withAccount.getAccountUser();
        if (account == null || !account.isActive()) {
            return;
        }
        String code = order.getCode() == null ? "" : order.getCode();
        String link = code.isBlank() ? "/don-hang" : "/don-hang/" + code;
        notificationService.notifyUser(account, type, title, body, link);
    }
}
