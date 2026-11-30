package com.example.myapplication.frontEnd.screens.profileViews

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController

@Composable
fun AppPolicyScreen(
    navController: NavController,

){

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("App Policy & Guidelines")

        Spacer(modifier = Modifier.height(16.dp))

        Text("1) Introduction", fontSize = 20.sp)
        Spacer(modifier = Modifier.height(20.dp))

        Text("Welcome to the Fidget campsite app. The terms \"we\", \"us\", \"our\"", fontSize = 16.sp)
        Spacer(modifier = Modifier.height(20.dp))

        Text("2) Changes To Terms", fontSize = 20.sp)
        Spacer(modifier = Modifier.height(20.dp))

        Text("We may amend these Terms from time to time to comply with any regulatory requirements or if there are changes to our business practices. " +
                "We will where reasonably possible to notify you of any material changes to these terms," +
                " however, every time you wish to use our Platform, please check these Terms to ensure you understand the terms that apply at the time. " +
                "Your use of our Platform will be subject to the most recent version of the Terms available on the Platform. " +
                "We recommend that you read through the Terms available on the Platform regularly so that you can be sure that you are aware of any changes that may apply to you.\n" +
                "\n", fontSize = 16.sp)
        Spacer(modifier = Modifier.height(20.dp))

        Text("3) Access and Use of Platform", fontSize = 20.sp)
        Spacer(modifier = Modifier.height(20.dp))

        Text("The Platform is currently made available to you for your personal, non-commercial use, free of charge.\n" +
                "\n" +
                "We do not guarantee that access to the Platform, or any content on it, will always be available or be uninterrupted. We may suspend, withdraw, discontinue or change all or any part of the Platform without notice to you.\n" +
                "\n" +
                "You must not misuse the Platform by knowingly introducing viruses, trojans, worms, logic bombs or any other material which is malicious or technologically harmful. " +
                "You must not attempt to gain unauthorised access to the Platform, the server on which the Platform is stored or any server, computer or database connected to the Platform. " +
                "You must not attack the Platform via a denial-of-service attack or a distributed denial-of service attack. " +
                "We will report any such breach to the relevant law enforcement authorities and we will co-operate with those authorities by disclosing your identity to them." +
                " In the event of such a breach, your right to use the Platform will cease immediately.", fontSize = 16.sp)
        Spacer(modifier = Modifier.height(22.dp))

        Text("4) Booking", fontSize = 20.sp)
        Spacer(modifier = Modifier.height(20.dp))

        Text("The Platform is a campsite search engine that provides users with comparisons for different offers for campsite rooms. " +
                "Fidget does not provide, own or control any of the campsite services and products that you can access through our Platform (the “Campsite Products”).", fontSize = 16.sp)
        Spacer(modifier = Modifier.height(22.dp))

        Text("5) Use of Platform", fontSize = 20.sp)
        Spacer(modifier = Modifier.height(20.dp))

        Text("As a condition of your use of our Platform, you agree that:\n" +
                "\n" +
                "you are at least 18 years of age;\n" +
                "you possess the legal authority to create a binding legal obligation;\n" +
                "you will use the Platform in accordance with these Terms;\n" +
                "you will only use this Platform for your private use to search for legitimate campsite deals;\n" +
                "if you use the Platform on behalf of someone else, you will inform them about the Terms that apply to any searches and/or bookings you have made on their behalf, including all rules and restrictions applicable thereto;\n" +
                "all information supplied by you to our Platform is true, accurate, current and complete; and\n" +
                "if you have a Fidget account, you will safeguard your account information and will supervise and be completely responsible for any use of your account by you and anyone other than you.\n" +
                "We retain the right at our sole discretion to deny access to anyone to our Platform and the services we offer, at any time and for any reason, including, but not limited to, for violation of these Terms.", fontSize = 16.sp)
        Spacer(modifier = Modifier.height(22.dp))

        Text("6) User Obligations and Responsibilities", fontSize = 20.sp)
        Spacer(modifier = Modifier.height(20.dp))

        Text("As a user of the Platform you are responsible for any User Content (text, photos, reviews, links, etc.) that you upload to Fidget. You must ensure that you have all the rights in respect of any content which you publish on the Fidget Platform and that any User Content does not violate the rights of third parties.\n" +
                "\n" +
                "In particular, you must not create and upload any User Content that:\n" +
                "\n" +
                "is advertising disguised as a review;\n" +
                "does not have specific content for a reviewed item;\n" +
                "is not objective or intentionally untrue;\n" +
                "is immoral, pornographic or in any other way offensive as determined in Fidget's sole discretion;\n" +
                "infringes upon the rights of third parties, in particular copyright;\n" +
                "violates applicable laws in any way or constitutes a criminal offence;\n" +
                "contains viruses or other computer programmes that may damage software or hardware or that may affect the use of computers;\n" +
                "is a survey or chain letter; or\n" +
                "is aimed at collecting or using personal data or harvesting electronic addresses from other users, especially for commercial purposes.\n" +
                "Additionally, you agree not to:\n" +
                "\n" +
                "use our Platform or its contents for any commercial purpose;\n" +
                "make any speculative, false, or fraudulent reservation or any reservation in anticipation of demand;\n" +
                "access, monitor or copy any content or information of our Platform using any robot, spider, scraper or other automated means or any manual process for any purpose without our express written permission;\n" +
                "violate the restrictions in any robot exclusion headers on our Platform or bypass or circumvent other measures employed to prevent or limit access to our Platform;\n" +
                "take any action that imposes, or may impose, in our discretion, an unreasonable or disproportionately large load on our infrastructure;\n" +
                "deep-link to any portion of our Platform (including, without limitation, the purchase path for any campsite services) for any purpose without our express written permission which we may withdraw at any time in our discretion; or\n" +
                "\"frame\", \"mirror\" or otherwise incorporate any part of our Platform into any other website without our prior written permission which we may withdraw at any time in our discretion.\n" +
                "If your activity on our Platform shows signs of fraud, abuse or suspicious activity, Fidget may deny its services to you, and close any associated Fidget accounts. " +
                "If you have conducted any fraudulent activity, Fidget reserves the right to take any necessary legal action and you may be liable for monetary losses to Fidget, including litigation costs and damages. " +
                "To contest the cancellation of a booking or freezing or closure of an account, please contact Fidget customer service.", fontSize = 16.sp)
        Spacer(modifier = Modifier.height(22.dp))

        Text("7) Intellectual Property Rights", fontSize = 20.sp)
        Spacer(modifier = Modifier.height(20.dp))

        Text("We are the owner or licensee of all intellectual property rights in our Platform and the Content (including, but not limited to, price and availability of campsite services) as well as the infrastructure used to provide such Content." +
                " While you may make limited copies of your itinerary (and related documents) for campsite reservations booked through our Platform, you agree not to otherwise " +
                "modify, copy, distribute, transmit, display, perform, reproduce, publish, license, create derivative works from, transfer, or sell or re-sell any information, software, products, or services obtained from or through this Platform.\n" +
                "\n" +
                "If you copy or use any part of the Platform in breach of the Terms, your right to use the Platform will cease immediately and you must destroy any copies of the materials you have made.\n" +
                "\n" +
                "You agree not to generate automated page impressions or content on the Platform.", fontSize = 16.sp)
        Spacer(modifier = Modifier.height(22.dp))

        Text("8) Availability of App", fontSize = 20.sp)
        Spacer(modifier = Modifier.height(20.dp))

        Text("We do not guarantee that our Platform will always be available, be uninterrupted, secure or free from bugs or viruses, nor that the Platform will be free from errors or omissions.\n" +
                "\n" +
                "We shall not be liable for any delay or failure to perform resulting from causes outside of our reasonable control, including, without limitation, any failure to perform due to unforeseen circumstances or cause beyond our control such as acts of God, war, terrorism, riots, embargoes, acts of civil or military authorities, fire," +
                " floods, accidents, strikes, epidemic or other natural disaster, shortages of transportation facilities, fuel, energy, labour or materials or a failure of public or private telecommunications networks.", fontSize = 16.sp)
        Spacer(modifier = Modifier.height(22.dp))

        Text("9) Our Liability is Limited", fontSize = 20.sp)
        Spacer(modifier = Modifier.height(20.dp))

        Text("Fidget makes no representations about the suitability of the Content displayed on our Platform for any purpose. " +
                "The display on our Platform of a Campsite Product or any Content does not in any way imply, suggest, or constitute any sponsorship or approval of such Campsite Product or such Content by such Campsite Provider, or any affiliation between such Campsite Provider and Fidget. " +
                "All Content and any other information provided on our Platform are provided “as is” without warranty of any kind. " +
                "Fidget disclaims all warranties and conditions that this Platform, its servers or any email sent from Fidget are free of viruses or other harmful components. " +
                "Fidget hereby disclaims all warranties and conditions with regard to any Content or any other information provided on our Platform, including all implied warranties and conditions of merchantability, fitness for a particular response, title and non-infringement.\n" +
                "\n" +
                "The Campsite Providers are independent from Fidget and are not agents or employees of Fidget. Fidget is not liable for the acts, errors, omissions, representations, warranties, breaches or negligence of any Campsite Provider, including for injuries, death, property damage, or other damages or expenses resulting therefrom. " +
                "Fidget will not be liable for any cancellation, overbooking, strike, force majeure or other causes beyond its direct control. Fidget does not accept responsibility for the uninterrupted accessibility to our Platform and may carry out technical or maintenance work on the Platform at any of its choosing.\n" +
                "\n" +
                "In no event shall Fidget be liable for any direct, indirect, punitive, incidental, special or consequential damages arising out of, or in any way connected with, your access to, display of or use of this Platform or with the delay or inability to access, display or use this Platform (including, but not limited to, your reliance upon opinions appearing on this Platform; " +
                "any computer viruses, information, software, linked sites, products and services obtaining through this Platform; or otherwise arising out of the access to, display of or use of this Platform) whether based on a theory of negligence, contract, tort, strict liability, consumer protection statutes, or otherwise, and even if Fidget has been advised of the possibility of such damages.\n" +
                "\n" +
                "If, despite the limitation above, Fidget is found liable for any loss or damage which arises out of, or in any way connected with, any of the occurrences described above, then the liability of Fidget will in no event exceed, in the aggregate, One-Hundred Pound (£ 100) or the equivalent in local currency.\n" +
                "\n" +
                "The limitation of liability reflects the allocation of risk between the parties. The limitations specified in this section will survive and apply even if any limited remedy specified in these Terms is found to have failed its essential purpose. The limitations of liability provided in these Terms survive the termination of your relationship with Fidget.\n" +
                "\n" +
                "Nothing in these Terms excludes or limits our liability for (a) death or personal injury caused by our negligence, (b) fraud or fraudulent misrepresentation, (c) or any other liability which cannot be excluded or limited by law.", fontSize = 16.sp)
        Spacer(modifier = Modifier.height(30.dp))
        Button(
            onClick = {
                navController.popBackStack()
            },
            modifier = Modifier.testTag("PolicyMenuBack")
        ) {
            Text("Back")
        }




    }

}