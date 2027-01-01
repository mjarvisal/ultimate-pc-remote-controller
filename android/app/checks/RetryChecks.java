package eu.pulzargames.remote;
public class RetryChecks {
    public static void main(String[] args){
        int count=0;
        for(int n=1;n!=0;n=RetryPolicy.next(n)){
            if(++count>3 || count!=n)throw new AssertionError();
        }
        if(count!=3 || RetryPolicy.next(0)!=0)throw new AssertionError();
        System.out.println("PASS: three saved-server attempts, no replay of manual pairing");
    }
}
